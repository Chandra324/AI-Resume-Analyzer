package AI_Driven.Resume.Analyzer;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Smart resume processing: the LLM extraction runs only when a resume is new or its text changed.
 * Same text (same hash) -> the stored profile is returned and Ollama is not called.
 */
@Service
public class ResumeService {

    private static final Logger log = LoggerFactory.getLogger(ResumeService.class);

    /** Bump when the extraction prompt or verification logic changes: stored profiles are then re-extracted. */
    public static final int EXTRACTOR_VERSION = 4;
    public static final String PASTED = "pasted-text";

    /** A resume plus its profile; {@code cached} is true when no LLM call was needed. */
    public record Result(ResumeEntity resume, UserProfile profile, boolean cached) {}

    private final ResumeRepository repo;
    private final ProfileService profileService;
    private final ObjectMapper mapper = new ObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    public ResumeService(ResumeRepository repo, ProfileService profileService) {
        this.repo = repo;
        this.profileService = profileService;
    }

    /** Whitespace-insensitive form of the text, so re-saving a file with different line endings is not a "change". */
    static String normalize(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n')
            .replaceAll("[ \\t\\u00A0]+", " ")          // runs of spaces/tabs -> one space
            .replaceAll(" ?\\n ?", "\n")                 // no spaces around line breaks
            .replaceAll("\\n{3,}", "\n\n").trim();
    }

    public Result getOrCreate(String resumeText, String fileName) {
        String text = normalize(resumeText);
        if (text.isEmpty()) throw new IllegalArgumentException("resume text is empty");
        String name = fileName == null || fileName.isBlank() ? PASTED : fileName.trim();
        String hash = JobNormalizer.sha256(text);

        Optional<ResumeEntity> byHash = repo.findByContentHash(hash);
        if (byHash.isPresent() && isCurrent(byHash.get())) {
            ResumeEntity r = byHash.get();
            r.setLastUsedAt(Instant.now());
            repo.save(r);
            log.info("Resume {} unchanged (hash {}...): reusing stored profile, no LLM call", r.getId(), hash.substring(0, 8));
            return new Result(r, toProfile(r), true);
        }

        // New text, or the stored profile is outdated/degraded: extract once (outside any DB transaction).
        UserProfile profile = profileService.buildProfile(text);
        boolean degraded = isDegraded(profile);

        ResumeEntity r = byHash.orElseGet(() ->
            // same file name with different content = the resume was modified: update that row in place
            PASTED.equals(name) ? null : repo.findFirstByFileNameOrderByLastUsedAtDesc(name).orElse(null));
        Instant now = Instant.now();
        if (r == null) {
            r = new ResumeEntity();
            r.setCreatedAt(now);
        }
        if (!hash.equals(r.getContentHash())) {      // content changed: embedding no longer valid
            r.setEmbedding(null);
            r.setEmbeddingModel(null);
            r.setEmbeddingHash(null);
        }
        r.setContentHash(hash);
        r.setFileName(name);
        r.setResumeText(text);
        r.setProfileJson(write(profile));
        r.setExtractorVersion(EXTRACTOR_VERSION);
        r.setDegraded(degraded);
        r.setUpdatedAt(now);
        r.setLastUsedAt(now);
        try {
            r = repo.save(r);
        } catch (DataIntegrityViolationException race) {          // a parallel request stored the same text first
            r = repo.findByContentHash(hash).orElseThrow(() -> race);
        }
        log.info("Resume {} extracted by LLM ({} skills{})", r.getId(),
            profile.getSkills() == null ? 0 : profile.getSkills().size(), degraded ? ", degraded fallback" : "");
        return new Result(r, withUserSkills(profile, r), false);
    }

    public Optional<Result> find(Long id) {
        return repo.findById(id).map(r -> {
            r.setLastUsedAt(Instant.now());
            repo.save(r);
            return new Result(r, toProfile(r), true);
        });
    }

    /** The most recently used resume, if any (so the dashboard can open without a new upload). */
    public Optional<Result> latest() {
        return repo.findFirstByOrderByLastUsedAtDesc().map(r -> new Result(r, toProfile(r), true));
    }

    public List<ResumeEntity> recent() { return repo.findTop20ByOrderByLastUsedAtDesc(); }

    public void save(ResumeEntity r) { repo.save(r); }

    public UserProfile toProfile(ResumeEntity r) {
        try {
            UserProfile p = mapper.readValue(r.getProfileJson(), UserProfile.class);
            p.setResumeText(r.getResumeText());
            // Profiles stored before the date-based calculation existed: derive experience from the work history now.
            int months = ProfileService.experienceMonths(r.getResumeText());
            if (months > 0) {
                int years = Math.max(1, (int) Math.round(months / 12.0));
                p.setExperienceMonths(months);
                p.setYearsOfExperience(years);
                p.setExperienceLevel(years <= 1 ? "fresher" : years <= 3 ? "junior" : years <= 6 ? "mid" : "senior");
            }
            return withUserSkills(p, r);
        } catch (Exception e) {
            throw new IllegalStateException("Stored profile of resume " + r.getId() + " is unreadable: " + e.getMessage(), e);
        }
    }

    static List<String> userSkills(ResumeEntity r) {
        String s = r.getUserSkills();
        return s == null || s.isBlank() ? List.of() : List.of(s.split("\\|"));
    }

    private static UserProfile withUserSkills(UserProfile p, ResumeEntity r) {
        List<String> own = userSkills(r);
        if (own.isEmpty()) return p;
        List<String> all = new ArrayList<>(p.getSkills() == null ? List.of() : p.getSkills());
        for (String s : own) if (all.stream().noneMatch(s::equalsIgnoreCase)) all.add(s);
        p.setSkills(all);
        p.setUserSkills(own);
        return p;
    }

    /** Adds the skills the user typed; several can be given, separated by commas. */
    public void addSkill(ResumeEntity r, String input) {
        List<String> typed = new ArrayList<>();
        for (String part : (input == null ? "" : input).split("[,;|\\n]")) {
            String s = part.trim().replaceAll("\\s+", " ");
            if (s.length() > 40) throw new IllegalArgumentException("Each skill can be up to 40 characters. Separate skills with commas.");
            if (!s.isEmpty() && typed.stream().noneMatch(s::equalsIgnoreCase)) typed.add(s);
        }
        if (typed.isEmpty()) throw new IllegalArgumentException("Type a skill.");
        List<String> known = toProfile(r).getSkills() == null ? List.of() : toProfile(r).getSkills();
        List<String> fresh = typed.stream().filter(s -> known.stream().noneMatch(s::equalsIgnoreCase)).toList();
        if (fresh.isEmpty()) throw new IllegalArgumentException(String.join(", ", typed) + ": already in your skills.");
        List<String> own = new ArrayList<>(userSkills(r));
        if (own.size() + fresh.size() > 30) throw new IllegalArgumentException("You can add up to 30 skills.");
        own.addAll(fresh);
        r.setUserSkills(String.join("|", own));
        repo.save(r);
    }

    public void removeSkill(ResumeEntity r, String skill) {
        List<String> own = new ArrayList<>(userSkills(r));
        own.removeIf(s -> s.equalsIgnoreCase(skill));
        r.setUserSkills(own.isEmpty() ? null : String.join("|", own));
        repo.save(r);
    }

    private boolean isCurrent(ResumeEntity r) {
        return r.getExtractorVersion() == EXTRACTOR_VERSION && !r.isDegraded()
            && r.getProfileJson() != null && !r.getProfileJson().isBlank();
    }

    /** The parse-failure fallback of ProfileService has no name and no summary. */
    static boolean isDegraded(UserProfile p) {
        boolean noName = p.getFullName() == null || p.getFullName().isBlank();
        boolean noSummary = p.getSummary() == null || p.getSummary().isBlank();
        return noName && noSummary;
    }

    private String write(UserProfile p) {
        try {
            UserProfile copy = mapper.readValue(mapper.writeValueAsString(p), UserProfile.class);
            copy.setResumeText(null);                 // the text is stored in its own column
            return mapper.writeValueAsString(copy);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot serialise profile: " + e.getMessage(), e);
        }
    }
}
