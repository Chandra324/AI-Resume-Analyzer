package AI_Driven.Resume.Analyzer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Matches one resume against the stored jobs.
 *
 * Score = rule-based score (exact + alias skill matching, experience, seniority; JobMatchingService)
 *         adjusted for location / remote eligibility / job type and for missing required skills,
 *         then nudged by embedding similarity (at most +10 points, 15% weight). No LLM-generated scores.
 *
 * Every (resume, job) result is stored and reused until the resume text, the job content, the scoring
 * configuration or the embedding model changes.
 */
@Service
public class MatchService {

    private static final Logger log = LoggerFactory.getLogger(MatchService.class);

    /** Bump when the scoring rules change: all cached results are then recomputed. */
    public static final String CONFIG_VERSION = "m6";   // m6: work mode / internship / location / C++ matching fixes; m3: stricter skill aliases; m2: JdSkillExtractor implied/variant skills

    public record Filters(int minScore, String workMode, String location, String company, int postedWithinDays) {
        public static Filters none() { return new Filters(0, "", "", "", 30); }
    }

    public record MatchPage(List<JobMatch> items, int page, int size, long totalElements, int totalPages) {}

    public record Overview(int compatibilityScore, long strongMatches, long goodMatches, long activeJobs,
                           List<String> topMissingSkills) {}

    public record ScoreStats(int jobs, int reused, int scored, int embeddingsComputed, boolean embeddingsAvailable) {}

    private static final Pattern FOREIGN = Pattern.compile(
        "united states|\\busa\\b|\\bu\\.s\\.|, us\\b|united kingdom|\\buk\\b|canada|germany|singapore|australia|\\buae\\b|dubai|united arab emirates|abu dhabi|\\beurope\\b|amsterdam|dublin|munich|sydney|melbourne|vancouver"
        + "|netherlands|france|ireland|poland|spain|brazil|mexico|israel|london|new york|san francisco|toronto|berlin"
        + "|japan|china|philippines|indonesia|malaysia|south africa|nigeria|argentina|colombia");

    private static final Pattern INDIA_WORD = Pattern.compile("\\bindia\\b");
    private static final Pattern OPEN_TO_INDIA = Pattern.compile("\\b(?:india|worldwide|anywhere|apac|asia|global)\\b");

    private final JobRepository jobs;
    private final JobMatchRepository matches;
    private final JobMatchingService scorer;
    private final EmbeddingService embeddings;
    private final ResumeService resumes;

    @Value("${match.semantic-min-score:30}") private int semanticMinScore;
    @Value("${match.max-new-embeddings:60}") private int maxNewEmbeddings;
    @Value("${app.user.country:India}") private String candidateCountry;

    public MatchService(JobRepository jobs, JobMatchRepository matches, JobMatchingService scorer,
                        EmbeddingService embeddings, ResumeService resumes) {
        this.jobs = jobs;
        this.matches = matches;
        this.scorer = scorer;
        this.embeddings = embeddings;
        this.resumes = resumes;
    }

    // ── scoring (cached) ─────────────────────────────────────────────────────

    /** Makes sure every ACTIVE job has an up-to-date stored score for this resume. */
    public ScoreStats ensureScored(ResumeEntity resume, UserProfile profile) {
        String embModel = embeddings.available() ? embeddings.modelId() : "";
        List<JobEntity> active = jobs.findByStatus(JobEntity.Status.ACTIVE);
        Map<Long, JobMatchEntity> rows = new HashMap<>();
        for (JobMatchEntity m : matches.findByResumeId(resume.getId())) rows.put(m.getJobId(), m);

        int[] budget = {maxNewEmbeddings};
        float[][] resumeVec = {null};
        boolean[] resumeVecTried = {false};
        int reused = 0, scored = 0, embedded = 0;
        List<JobMatchEntity> toSave = new ArrayList<>();

        for (JobEntity job : active) {
            JobMatchEntity row = rows.get(job.getId());
            if (isFresh(row, resume, job, embModel, budget[0] > 0)) { reused++; continue; }

            JobMatch jm = toJobMatch(job);
            scorer.scoreOne(jm, profile);
            int rule = jm.getMatchScore();

            List<String> missingRequired = JdSkillExtractor.requiredMissing(job.getTitle(), job.getDescription(),
                resume.getResumeText() + "\n" + String.join("\n", ResumeService.userSkills(resume)));
            List<String> notes = new ArrayList<>();
            int adjusted = adjust(rule, job, profile, missingRequired, notes);

            Integer sem = null;
            boolean pending = false;
            if (!embModel.isEmpty() && adjusted >= semanticMinScore) {
                if (!resumeVecTried[0]) { resumeVec[0] = resumeVector(resume, profile); resumeVecTried[0] = true; }
                if (resumeVec[0] != null) {
                    float[] jv = storedJobVector(job);
                    if (jv == null && budget[0] > 0) {
                        jv = embeddings.embed(jobText(job), false);
                        budget[0]--;
                        if (jv != null) {
                            jobs.saveEmbedding(job.getId(), EmbeddingService.encode(jv), embeddings.modelId(), job.getContentHash());
                            embedded++;
                        }
                    }
                    if (jv != null) sem = EmbeddingService.similarityScore(EmbeddingService.cosine(resumeVec[0], jv));
                    else pending = true;
                }
            }
            int fin = adjusted;
            if (sem != null) fin = Math.min(adjusted + 10, (int) Math.round(0.85 * adjusted + 0.15 * sem));
            fin = Math.max(0, Math.min(100, fin));

            if (row == null) row = new JobMatchEntity();
            row.setResumeId(resume.getId());
            row.setJobId(job.getId());
            row.setJob(job);                         // keeps the read-only association consistent in this session
            row.setScore(fin);
            row.setRuleScore(rule);
            row.setSemanticScore(sem);
            row.setMatchedSkills(join(jm.getMatchedSkills()));
            row.setMissingSkills(join(jm.getMissingSkills()));
            row.setMissingRequired(join(missingRequired));
            row.setReason(reason(job, profile, jm.getMatchedSkills(), missingRequired, notes, sem));
            row.setResumeHash(resume.getContentHash());
            row.setJobHash(job.getContentHash());
            row.setConfigVersion(CONFIG_VERSION);
            row.setEmbeddingModel(embModel);
            row.setSemanticPending(pending);
            row.setComputedAt(Instant.now());
            toSave.add(row);
            scored++;
        }
        if (!toSave.isEmpty()) matches.saveAll(toSave);
        log.info("Matching resume {}: {} jobs, {} reused, {} (re)scored, {} new embeddings",
            resume.getId(), active.size(), reused, scored, embedded);
        return new ScoreStats(active.size(), reused, scored, embedded, !embModel.isEmpty());
    }

    private static boolean isFresh(JobMatchEntity row, ResumeEntity resume, JobEntity job, String embModel, boolean budgetLeft) {
        if (row == null) return false;
        if (!Objects.equals(row.getResumeHash(), resume.getContentHash())) return false;
        if (!Objects.equals(row.getJobHash(), job.getContentHash())) return false;
        if (!CONFIG_VERSION.equals(row.getConfigVersion())) return false;
        if (!Objects.equals(row.getEmbeddingModel() == null ? "" : row.getEmbeddingModel(), embModel)) return false;
        return !(row.isSemanticPending() && budgetLeft);       // retry the embeddings that did not fit last time
    }

    /** Location / eligibility / job-type / missing-requirement adjustments. Adds plain-language notes. */
    int adjust(int rule, JobEntity job, UserProfile profile, List<String> missingRequired, List<String> notes) {
        int s = rule;
        String loc = job.getLocation() == null ? "" : job.getLocation().toLowerCase(Locale.ROOT);
        String city = firstToken(profile.getLocation());
        boolean india = "india".equalsIgnoreCase(candidateCountry.trim());

        if ("REMOTE".equals(job.getWorkMode())) {
            if (india && !remoteEligible(loc)) {
                s = Math.min(s, 20);
                notes.add("remote role, but not open to candidates in " + candidateCountry);
            } else {
                notes.add("remote");
            }
        } else if (!loc.isBlank()) {
            if (!city.isEmpty() && loc.contains(city)) {
                s = Math.min(100, s + 3);
                notes.add(capitalize(city) + " matches your location");
            } else if (india && FOREIGN.matcher(loc).find() && !INDIA_WORD.matcher(loc).find()) {
                s = (int) Math.round(s * 0.6);
                notes.add("located outside " + candidateCountry);
            }
        }
        String level = profile.getExperienceLevel() == null ? "" : profile.getExperienceLevel().toLowerCase(Locale.ROOT);
        if ("INTERNSHIP".equals(job.getEmploymentType()) && !level.contains("fresher")) {
            s = (int) Math.round(s * 0.5);
            notes.add("internship");
        }
        if (!missingRequired.isEmpty()) s -= Math.min(9, 3 * missingRequired.size());
        return Math.max(0, Math.min(100, s));
    }

    static boolean remoteEligibleRegion(String lowerText) { return OPEN_TO_INDIA.matcher(lowerText).find(); }

    /** "Remote - Worldwide / India / APAC" is open to India; "Remote - Germany, Poland" is not. */
    static boolean remoteEligible(String lowerLocation) {
        String rest = lowerLocation.replace("remote", "").replaceAll("[^a-z]", "");
        if (rest.isEmpty()) return true;
        return OPEN_TO_INDIA.matcher(lowerLocation).find();
    }

    private static String firstToken(String location) {
        if (location == null) return "";
        String first = location.toLowerCase(Locale.ROOT).split("[,/(]")[0].trim();
        return first.equals("india") ? "" : first;
    }

    private String reason(JobEntity job, UserProfile profile, List<String> matched, List<String> missingRequired,
                          List<String> notes, Integer sem) {
        List<String> parts = new ArrayList<>();
        if (matched != null && !matched.isEmpty()) {
            List<String> shown = matched.subList(0, Math.min(6, matched.size()));
            parts.add("Matches " + matched.size() + " of your skills (" + String.join(", ", shown) + (matched.size() > shown.size() ? ", ..." : "") + ")");
        } else {
            parts.add("None of your listed skills appear in the posting");
        }
        if (job.getMinYears() != null) {
            int mine = profile.getYearsOfExperience();
            parts.add(mine >= job.getMinYears()
                ? "asks " + job.getMinYears() + "+ yrs, you have " + mine
                : "asks " + job.getMinYears() + "+ yrs, you have " + mine + " (gap)");
        }
        parts.addAll(notes);
        if (sem != null && sem >= 60) parts.add("resume is semantically close (" + sem + "%)");
        if (!missingRequired.isEmpty()) parts.add("required but not on your resume: " + String.join(", ", missingRequired));
        String r = String.join("; ", parts) + ".";
        return r.length() > 1190 ? r.substring(0, 1190) : r;
    }

    // ── embeddings ───────────────────────────────────────────────────────────

    private float[] resumeVector(ResumeEntity resume, UserProfile profile) {
        StringBuilder sb = new StringBuilder();
        if (profile.getCurrentRole() != null) sb.append(profile.getCurrentRole()).append(". ");
        if (profile.getTargetRoles() != null) sb.append("Target roles: ").append(String.join(", ", profile.getTargetRoles())).append(". ");
        if (profile.getSkills() != null) sb.append("Skills: ").append(String.join(", ", profile.getSkills())).append(". ");
        if (profile.getProjects() != null && !profile.getProjects().isEmpty())
            sb.append("Projects: ").append(String.join(", ", profile.getProjects())).append(". ");
        if (profile.getSummary() != null) sb.append(profile.getSummary());
        String text = sb.toString();
        String hash = JobNormalizer.sha256(text + "|" + embeddings.modelId());
        if (resume.getEmbedding() != null && hash.equals(resume.getEmbeddingHash())
            && embeddings.modelId().equals(resume.getEmbeddingModel())) {
            return EmbeddingService.decode(resume.getEmbedding());              // reuse, no model call
        }
        float[] v = embeddings.embed(text, true);
        if (v != null) {
            resume.setEmbedding(EmbeddingService.encode(v));
            resume.setEmbeddingModel(embeddings.modelId());
            resume.setEmbeddingHash(hash);
            resumes.save(resume);
        }
        return v;
    }

    private float[] storedJobVector(JobEntity job) {
        if (job.getEmbedding() != null && Objects.equals(job.getEmbeddingHash(), job.getContentHash())
            && embeddings.modelId().equals(job.getEmbeddingModel()))
            return EmbeddingService.decode(job.getEmbedding());
        return null;
    }

    private static String jobText(JobEntity job) {
        String d = job.getDescription() == null ? "" : job.getDescription();
        return job.getTitle() + " at " + job.getCompany() + ". " + (d.length() > 1000 ? d.substring(0, 1000) : d);
    }

    // ── reading results ──────────────────────────────────────────────────────

    /** Drops the stored scores of a resume so they are computed again (its skills changed). */
    public void forget(Long resumeId) { matches.deleteByResumeId(resumeId); }

    /** How many open jobs mention this skill, whatever their score. */
    public long countMentioning(String skill) {
        return jobs.findByStatus(JobEntity.Status.ACTIVE).stream()
            .filter(j -> scorer.mentions(j.getTitle() + " " + nz(j.getDescription()), skill)).count();
    }

    /** One page of ranked matches (scores are made current first; cached rows are reused). */
    public MatchPage page(ResumeEntity resume, UserProfile profile, Filters f, int page, int size) {
        ensureScored(resume, profile);
        return readPage(resume.getId(), f, page, size);
    }

    MatchPage readPage(Long resumeId, Filters f, int page, int size) {
        int p = Math.max(0, page), sz = Math.max(1, Math.min(100, size));
        Instant since = f.postedWithinDays() <= 0 ? Instant.EPOCH : Instant.now().minus(Duration.ofDays(f.postedWithinDays()));
        Page<JobMatchEntity> res = matches.page(resumeId, JobEntity.Status.ACTIVE, Math.max(1, f.minScore()),   // score 0 = outside the candidate's experience range, never shown
            nz(f.workMode()).toUpperCase(Locale.ROOT), nz(f.location()).toLowerCase(Locale.ROOT),
            nz(f.company()).toLowerCase(Locale.ROOT), since, PageRequest.of(p, sz));
        List<JobMatch> items = new ArrayList<>();
        for (JobMatchEntity m : res.getContent()) items.add(toDto(m));
        return new MatchPage(items, p, sz, res.getTotalElements(), res.getTotalPages());
    }

    /** Resume-level view: compatibility with the current market and the skills that would unlock the most jobs. */
    public Overview overview(Long resumeId) {
        MatchPage top = readPage(resumeId, new Filters(0, "", "", "", 0), 0, 30);
        int avg10 = 0;
        List<JobMatch> first10 = top.items().subList(0, Math.min(10, top.items().size()));
        if (!first10.isEmpty()) avg10 = (int) Math.round(first10.stream().mapToInt(JobMatch::getMatchScore).average().orElse(0));
        Map<String, Integer> gap = new HashMap<>();
        // only roles that are realistic for this resume: gaps of unrelated jobs say nothing about what to learn
        for (JobMatch j : top.items())
            if (j.getMatchScore() >= 40 && j.getMissingRequiredSkills() != null)
                for (String s : j.getMissingRequiredSkills()) gap.merge(s, 1, Integer::sum);
        List<String> topMissing = gap.entrySet().stream()
            .sorted(Comparator.comparing((Map.Entry<String, Integer> e) -> -e.getValue()).thenComparing(Map.Entry::getKey))
            .limit(8).map(Map.Entry::getKey).toList();
        return new Overview(avg10,
            matches.countActiveAtLeast(resumeId, JobEntity.Status.ACTIVE, 70),
            matches.countActiveAtLeast(resumeId, JobEntity.Status.ACTIVE, 50),
            matches.countActiveAtLeast(resumeId, JobEntity.Status.ACTIVE, 1), topMissing);   // active openings that fit the experience
    }

    // ── mapping ──────────────────────────────────────────────────────────────

    JobMatch toJobMatch(JobEntity e) {
        JobMatch j = new JobMatch();
        j.setId(e.getId());
        j.setSource(e.getSource());
        j.setTitle(e.getTitle());
        j.setCompany(e.getCompany());
        j.setLocation(e.getLocation());
        j.setApplyUrl(e.getApplyUrl());
        j.setJobDescription(e.getDescription());
        j.setPostedDate(e.getPostedAt() == null ? "" : e.getPostedAt().toString());
        j.setSalaryRange(e.getSalaryRange());
        j.setCompanyType(e.getCompanyType());
        j.setWorkMode(e.getWorkMode());
        j.setEmploymentType(e.getEmploymentType());
        j.setMinYears(e.getMinYears());
        j.setStatus(e.getStatus().name());
        j.setFirstSeen(e.getFirstSeen() == null ? null : e.getFirstSeen().toString());
        return j;
    }

    private JobMatch toDto(JobMatchEntity m) {
        JobMatch j = toJobMatch(m.getJob());
        String d = j.getJobDescription();
        if (d != null && d.length() > 1500) j.setJobDescription(d.substring(0, 1500));   // keep list responses light
        j.setMatchScore(m.getScore());
        j.setMatchedSkills(split(m.getMatchedSkills()));
        j.setMissingSkills(split(m.getMissingSkills()));
        j.setMissingRequiredSkills(split(m.getMissingRequired()));
        j.setReason(m.getReason());
        j.setSemanticScore(m.getSemanticScore());
        return j;
    }

    private static String join(List<String> l) { return l == null ? "" : String.join("|", l); }
    private static List<String> split(String s) {
        if (s == null || s.isEmpty()) return List.of();
        return Arrays.asList(s.split("\\|"));
    }
    private static String nz(String s) { return s == null ? "" : s.trim(); }
    private static String capitalize(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }
}
