package AI_Driven.Resume.Analyzer;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * All REST endpoints for the AI Resume system.
 *
 * Flow:
 * 1. POST /api/v1/resume/upload      → parse resume, return UserProfile
 * 2. POST /api/v1/resume/search      → search + score jobs automatically
 * 3. POST /api/v1/resume/analyze     → analyze resume vs single JD
 * 4. POST /api/v1/resume/cover-letter → generate cover letter for one job
 */
@RestController
@RequestMapping("/api/v1/resume")
@CrossOrigin(origins = "http://localhost:3000")
public class ResumeController {

    private final ResumeAnalyzerService analyzerService;
    private final ProfileService        profileService;
    private final JobSearchService      jobSearchService;
    private final JobMatchingService    jobMatchingService;
    private final CareerPortalService   careerPortalService;
    private final ResumeFileParser      fileParser;
    private final CompanyBoardService   companyBoardService;
    private final HiringPostService     hiringPostService;
    private final ResumeService         resumeService;
    private final JobSyncService        jobSyncService;

    /** The most recently used stored resume, so an upload on either tab applies everywhere (survives restarts). */
    private UserProfile currentProfile() {
        return resumeService.latest().map(ResumeService.Result::profile).orElse(null);
    }

    public ResumeController(ResumeAnalyzerService analyzerService,
                            ProfileService profileService,
                            JobSearchService jobSearchService,
                            JobMatchingService jobMatchingService,
                            CareerPortalService careerPortalService,
                            ResumeFileParser fileParser,
                            CompanyBoardService companyBoardService,
                            HiringPostService hiringPostService,
                            ResumeService resumeService,
                            JobSyncService jobSyncService) {
        this.jobSyncService = jobSyncService;
        this.resumeService = resumeService;
        this.hiringPostService = hiringPostService;
        this.fileParser = fileParser;
        this.companyBoardService = companyBoardService;
        this.analyzerService    = analyzerService;
        this.profileService     = profileService;
        this.jobSearchService   = jobSearchService;
        this.jobMatchingService = jobMatchingService;
        this.careerPortalService = careerPortalService;
    }

    /** STEP 1: Upload resume. Body: { "resumeText": "..." } */
    @PostMapping("/upload")
    public ResponseEntity<?> uploadResume(@RequestBody Map<String, String> body) {
        String resumeText = body.get("resumeText");
        if (resumeText == null || resumeText.isBlank()) {
            return ResponseEntity.badRequest().body("resumeText is required");
        }
        UserProfile profile = resumeService.getOrCreate(resumeText, null).profile();
        return ResponseEntity.ok(profile);
    }

    /** STEP 1 (file version): upload PDF / DOCX / TXT resume as multipart field "file". */
    @PostMapping(value = "/upload-file", consumes = "multipart/form-data")
    public ResponseEntity<?> uploadResumeFile(@RequestParam("file") org.springframework.web.multipart.MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return ResponseEntity.badRequest().body("file is required");
        }
        String text;
        try {
            text = fileParser.extractText(file);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (Exception e) {
            return ResponseEntity.badRequest().body("Could not read file: " + e.getMessage());
        }
        if (text == null || text.isBlank()) {
            return ResponseEntity.badRequest().body("No text found in the file (scanned PDFs are not supported).");
        }
        UserProfile profile = resumeService.getOrCreate(text, file.getOriginalFilename()).profile();
        return ResponseEntity.ok(profile);
    }

    /** STEP 2: Auto search — finds jobs from Naukri, LinkedIn, Indeed, scores & ranks them. */
    @PostMapping("/search")
    public ResponseEntity<?> searchJobs(@RequestBody Map<String, String> body) {
        UserProfile profile = currentProfile();
        if (profile == null) {
            return ResponseEntity.badRequest().body("Please upload your resume first via /upload");
        }

        String platform = body == null ? "both" : body.getOrDefault("platform", "both");

        // 1. Every source, every time, driven by THIS resume (queries/cities/skills are derived from it).
        //    Company career boards and LinkedIn "we are hiring" posts run in the background in parallel
        //    while the job boards are searched.
        boolean webOnly = "adzuna".equals(platform);
        java.util.concurrent.CompletableFuture<List<JobMatch>> boardsF = webOnly
            ? java.util.concurrent.CompletableFuture.completedFuture(List.<JobMatch>of())
            : java.util.concurrent.CompletableFuture.supplyAsync(
                () -> relevantOnly(companyBoardService.fetchIndiaTechJobs(), profile));
        java.util.concurrent.CompletableFuture<List<JobMatch>> postsF = webOnly
            ? java.util.concurrent.CompletableFuture.completedFuture(List.<JobMatch>of())
            : java.util.concurrent.CompletableFuture.supplyAsync(
                () -> hiringPostService.search(jobSearchService.buildQueries(profile), profile.getLocation(), 25));

        List<JobMatch> rawJobs = new ArrayList<>(jobSearchService.searchJobs(profile, platform));
        String focus = body == null ? "" : body.getOrDefault("focus", "").trim();
        if (!focus.isEmpty()) rawJobs.addAll(jobSearchService.searchCompanies(profile, focus));
        rawJobs.addAll(safeJoin(boardsF));
        rawJobs.addAll(safeJoin(postsF));
        rawJobs = jobSearchService.dedupe(rawJobs);

        // Tell the user plainly when a source returned little because it was throttled/blocked.
        List<String> notes = new ArrayList<>();
        if (!webOnly) {
            long li = rawJobs.stream().filter(j -> "linkedin".equals(j.getSource())).count();
            long posts = rawJobs.stream().filter(j -> "linkedin-post".equals(j.getSource())).count();
            if (jobSearchService.isLinkedInThrottled())
                notes.add("LinkedIn jobs: LinkedIn rate-limited this server (got " + li + "). Wait a minute or two and search again.");
            else if (li == 0)
                notes.add("LinkedIn jobs: none returned this time.");
            if (!hiringPostService.getLastNote().isBlank())
                notes.add("LinkedIn hiring posts: " + hiringPostService.getLastNote() + " (got " + posts + "). Try again later.");
            else if (posts == 0)
                notes.add("LinkedIn hiring posts: no recent matching posts found.");
        }
        lastNotes = notes;

        boolean foundNothing = rawJobs.isEmpty();

        // 2. If everything returned nothing, use fallback cards (direct search links)
        if (rawJobs.isEmpty()) {
            rawJobs = buildFallbackJobs(profile);
        }

        // 3. Fetch full descriptions for postings that only have a title (far more accurate scoring).
        //    Sequential with a pause, capped: LinkedIn throttles bursts.
        // First reuse descriptions fetched in earlier searches (free): coverage grows with every search.
        for (JobMatch job : rawJobs) {
            boolean noDesc = job.getJobDescription() == null || job.getJobDescription().isBlank();
            String cached = noDesc ? jobSearchService.cachedDescription(job.getApplyUrl()) : null;
            if (cached != null) job.setJobDescription(cached);
        }
        int budget = 120;
        for (JobMatch job : rawJobs) {
            if (budget <= 0) break;
            boolean noDesc      = job.getJobDescription() == null || job.getJobDescription().isBlank();
            boolean hasUrl      = job.getApplyUrl() != null && job.getApplyUrl().startsWith("http");
            boolean scrapeable  = List.of("naukri", "linkedin", "indeed").contains(job.getSource());
            if (noDesc && hasUrl && scrapeable) {
                budget--;
                try { Thread.sleep(400); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
                String desc = jobSearchService.fetchJobDescription(job.getApplyUrl());
                if (desc != null && !desc.isBlank()) job.setJobDescription(desc);
            }
        }

        // Drop postings whose page says they are closed / removed (only active openings are shown)
        int before = rawJobs.size();
        rawJobs.removeIf(j -> jobSearchService.isClosed(j.getApplyUrl()));
        int removed = before - rawJobs.size();
        if (removed > 0) {
            List<String> n2 = new ArrayList<>(lastNotes);
            n2.add("Removed " + removed + " closed/expired postings.");
            lastNotes = n2;
        }

        // Keep what was found, so the Dashboard lists it too (not the search-link fallback cards).
        if (!foundNothing) {
            try { jobSyncService.saveSearchResults(rawJobs); }
            catch (Exception e) { System.err.println("[Search] could not save results: " + e.getMessage()); }
        }

        // 4. Tag company type (GCC / MNC / Services / Product / Startup / Staffing / Other), score and rank
        rawJobs.forEach(j -> j.setCompanyType(CompanyClassifier.classify(j.getCompany(), j.getSource())));
        List<JobMatch> ranked = jobMatchingService.scoreAndRankJobs(rawJobs, profile);
        return ResponseEntity.ok(ranked);
    }

    // ─────────────────────────────────────────────────────────────────────────
    //  FALLBACK JOBS  (shown when live scraping is blocked by bot-protection)
    //  Includes LinkedIn + Naukri + Indeed search links for all India cities
    // ─────────────────────────────────────────────────────────────────────────
    private List<JobMatch> buildFallbackJobs(UserProfile profile) {
        List<String> roles      = profile.getTargetRoles();
        String primaryRole      = (roles != null && !roles.isEmpty()) ? roles.get(0) : "Java Developer";

        List<String> candidateSkills = profile.getSkills() == null ? List.of() : profile.getSkills();

        // Seed description with ~60% of candidate's skills so match score is meaningful
        int seededCount = (int) Math.ceil(candidateSkills.size() * 0.60);
        seededCount     = Math.min(seededCount, candidateSkills.size());
        List<String> seededSkills = candidateSkills.stream().limit(seededCount)
            .collect(java.util.stream.Collectors.toList());

        int    years        = profile.getYearsOfExperience();
        String level        = profile.getExperienceLevel();
        String skillsLine   = seededSkills.isEmpty() ? "" : "Required skills: " + String.join(", ", seededSkills);
        String expLine      = "Experience: " + years + " years";
        String fullTimeLine = "Full-time position";

        // Search-link cards have no real job text. Don't seed them with the candidate's own skills,
        // otherwise they score a fake ~85%. Real descriptions are fetched from the pages instead.
        String seededDesc = "";

        Instant now       = Instant.now();
        int     idx       = 0;

        List<String> indiaCities    = List.of("Bengaluru", "Hyderabad", "Chennai", "Pune", "Delhi");
        List<String> otherCountries = List.of("United States", "Australia");

        String encodedRole = URLEncoder.encode(primaryRole, StandardCharsets.UTF_8);
        String roleSlug    = toSlug(primaryRole);
        String expParamNaukri  = "junior".equalsIgnoreCase(level) ? "?experience=1-3" :
                                 "mid".equalsIgnoreCase(level)    ? "?experience=3-6" : "";
        String expParamIndeed  = "junior".equalsIgnoreCase(level) ? "&explvl=entry_level" :
                                 "mid".equalsIgnoreCase(level)    ? "&explvl=mid_level"   : "";

        List<JobMatch> jobs = new ArrayList<>();

        // (LinkedIn cards removed: linkedin.com is blocked by many organizations)

        // ── Naukri (India only) ─────────────────────────────────────────
        for (String city : indiaCities) {
            String locSlug = toSlug(city);
            JobMatch j = makeCard("naukri", primaryRole, "Naukri Jobs", city, seededDesc,
                "https://www.naukri.com/" + roleSlug + "-jobs-in-" + locSlug + expParamNaukri,
                now, idx++);
            jobs.add(j);
        }

        // ── Indeed India ────────────────────────────────────────────────
        for (String city : indiaCities) {
            String encCity = URLEncoder.encode(city + ", India", StandardCharsets.UTF_8);
            JobMatch j = makeCard("indeed", primaryRole, "Indeed Jobs", city, seededDesc,
                "https://in.indeed.com/jobs?q=" + encodedRole + "&l=" + encCity + expParamIndeed + "&sort=date",
                now, idx++);
            jobs.add(j);
        }

        // ── Indeed US ──────────────────────────────────────────────────
        JobMatch indeedUS = makeCard("indeed", primaryRole, "Indeed Jobs", "United States", seededDesc,
            "https://www.indeed.com/jobs?q=" + encodedRole + expParamIndeed + "&sort=date",
            now, idx++);
        jobs.add(indeedUS);

        return jobs;
    }

    private JobMatch makeCard(String source, String title, String company, String location,
                               String desc, String url, Instant baseTime, int idx) {
        JobMatch j = new JobMatch();
        j.setSource(source);
        j.setTitle(title);
        j.setCompany(company);
        j.setLocation(location);
        j.setSalaryRange("Not disclosed");
        j.setJobDescription(desc);
        j.setPostedDate(baseTime.minusSeconds((long) idx * 3600).toString());
        j.setApplyUrl(url);
        return j;
    }

    private String toSlug(String text) {
        return text.toLowerCase()
            .replaceAll("[^a-z0-9 ]", "").trim().replace(" ", "-");
    }

    /**
     * CAREER PORTALS: Finds companies matching YOUR skills, fetches real job openings,
     * scores each job against your resume, returns ranked results.
     */
    @PostMapping("/career-portals")
    public ResponseEntity<?> searchCareerPortals() {
        UserProfile profile = currentProfile();
        if (profile == null)
            return ResponseEntity.badRequest().body("Please upload your resume first");

        // Real openings from company job-board APIs first, then the scraped company-page links.
        List<JobMatch> raw = new ArrayList<>(relevantOnly(companyBoardService.fetchIndiaTechJobs(), profile));
        raw.addAll(careerPortalService.searchCareerPortals(profile));
        raw.forEach(j -> j.setCompanyType(CompanyClassifier.classify(j.getCompany(), j.getSource())));
        List<JobMatch> ranked = jobMatchingService.scoreAndRankJobs(raw, profile);
        return ResponseEntity.ok(ranked);
    }

    /** Generate cover letter. */
    @PostMapping("/cover-letter")
    public ResponseEntity<?> generateCoverLetter(@RequestBody JobMatch job) {
        UserProfile profile = currentProfile();
        if (profile == null) return ResponseEntity.badRequest().body("Please upload your resume first");
        String coverLetter = jobMatchingService.generateCoverLetter(job, profile);
        return ResponseEntity.ok(Map.of("coverLetter", coverLetter == null ? "" : coverLetter));
    }

    /** Auto-apply placeholder — requires Playwright/Selenium for real submission. */
    @PostMapping("/auto-apply")
    public ResponseEntity<?> autoApply(@RequestBody JobMatch job) {
        return ResponseEntity.status(501).body(
            "Auto-submit requires browser automation. Enable Mode A to open Apply URLs.");
    }

    /** Get stored profile. */
    @GetMapping("/profile")
    public ResponseEntity<?> getProfile() {
        UserProfile profile = currentProfile();
        if (profile == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(profile);
    }

    /** The search queries derived from the stored resume (used by the UI to build Naukri/Indeed links). */
    @GetMapping("/search-queries")
    public ResponseEntity<?> searchQueries() {
        UserProfile profile = currentProfile();
        if (profile == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(jobSearchService.buildQueries(profile));
    }

    private volatile List<String> lastNotes = List.of();

    /** Plain-language notes about sources that were throttled/blocked in the last search. */
    @GetMapping("/search-notes")
    public List<String> searchNotes() { return lastNotes; }

    private static <T> List<T> safeJoin(java.util.concurrent.CompletableFuture<List<T>> f) {
        try { return f.get(150, java.util.concurrent.TimeUnit.SECONDS); }
        catch (Exception e) { System.err.println("[Search] background source failed: " + e.getMessage()); return List.of(); }
    }

    /**
     * Keep jobs relevant to THIS resume: the title shares a role word or skill with the resume, or the
     * description mentions one of the candidate's skills (whole-word match, so "java" ≠ "javascript").
     * Jobs with no text at all are kept (nothing to judge by).
     */
    private List<JobMatch> relevantOnly(List<JobMatch> in, UserProfile p) {
        java.util.Set<String> generic = java.util.Set.of("developer", "engineer", "software", "senior", "junior", "lead",
            "the", "and", "for", "with", "intern", "associate");
        List<String> roleWords = new ArrayList<>();
        if (p.getTargetRoles() != null) for (String r : p.getTargetRoles()) {
            if (r == null) continue;
            for (String w : r.toLowerCase().split("[^a-z0-9+#.]+"))
                if (w.length() > 2 && !generic.contains(w) && !roleWords.contains(w)) roleWords.add(w);
        }
        // Only the resume's main skills count (generic ones like Git/Agile/HTML would let any job through).
        List<java.util.regex.Pattern> skillPats = new ArrayList<>();
        for (String s : ProfileFocus.primarySkills(p, 10)) skillPats.add(ProfileService.skillPattern(s));
        if (p.getUserSkills() != null)
            for (String s : p.getUserSkills()) skillPats.add(ProfileService.skillPattern(s));
        List<JobMatch> out = new ArrayList<>();
        for (JobMatch j : in) {
            String t = j.getTitle() == null ? "" : j.getTitle().toLowerCase();
            String d = j.getJobDescription() == null ? "" : j.getJobDescription().toLowerCase();
            java.util.Set<String> titleTokens = ProfileFocus.tokens(t);
            boolean ok = d.isBlank();
            for (String w : roleWords) if (!ok && titleTokens.contains(w)) ok = true;
            for (java.util.regex.Pattern sp : skillPats) {
                if (ok) break;
                if (sp.matcher(t).find() || sp.matcher(d).find()) ok = true;
            }
            if (ok) out.add(j);
        }
        return out;
    }

    /** AI provider failures (bad key, network, rate limit) → readable 502 instead of a raw 500. */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<String> handleAiFailure(RuntimeException e) {
        return ResponseEntity.status(502).body("AI request failed: " + e.getMessage());
    }

    /** Analyze resume vs manually pasted JD. */
    @PostMapping("/analyze")
    public ResponseEntity<String> analyze(@RequestBody AnalysisRequest request) {
        if (request.getResumeText() == null || request.getResumeText().isBlank()
                || request.getJobDescription() == null || request.getJobDescription().isBlank()) {
            return ResponseEntity.badRequest().body("resumeText and jobDescription are required");
        }
        String result = analyzerService.analyzeResume(
            request.getResumeText(), request.getJobDescription());
        return ResponseEntity.ok(result);
    }
}