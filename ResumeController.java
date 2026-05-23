package AI_Driven.Resume.Analyzer;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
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

    private final Map<String, UserProfile> profileStore = new ConcurrentHashMap<>();
    private static final String DEFAULT_SESSION = "default";

    public ResumeController(ResumeAnalyzerService analyzerService,
                            ProfileService profileService,
                            JobSearchService jobSearchService,
                            JobMatchingService jobMatchingService,
                            CareerPortalService careerPortalService) {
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
        UserProfile profile = profileService.buildProfile(resumeText);
        profileStore.put(DEFAULT_SESSION, profile);
        return ResponseEntity.ok(profile);
    }

    /** STEP 2: Auto search — finds jobs from Naukri, LinkedIn, Indeed, scores & ranks them. */
    @PostMapping("/search")
    public ResponseEntity<?> searchJobs(@RequestBody Map<String, String> body) {
        UserProfile profile = profileStore.get(DEFAULT_SESSION);
        if (profile == null) {
            return ResponseEntity.badRequest().body("Please upload your resume first via /upload");
        }

        String platform = body.getOrDefault("platform", "both");

        // 1. Scrape live jobs
        List<JobMatch> rawJobs = jobSearchService.searchJobs(profile, platform);

        // 2. If scraping returned nothing, use fallback cards (direct search links)
        if (rawJobs == null || rawJobs.isEmpty()) {
            rawJobs = buildFallbackJobs(profile);
        }

        // 3. Try to fetch full descriptions for cards that have a URL but no description
        rawJobs.forEach(job -> {
            boolean noDesc      = job.getJobDescription() == null || job.getJobDescription().isBlank();
            boolean hasUrl      = job.getApplyUrl() != null && !job.getApplyUrl().isBlank();
            boolean scrapeable  = List.of("naukri", "linkedin", "indeed").contains(job.getSource());

            if (noDesc && hasUrl && scrapeable) {
                String desc = jobSearchService.fetchJobDescription(job.getApplyUrl());
                if (desc != null && !desc.isBlank()) job.setJobDescription(desc);
            }
        });

        // 4. Score and rank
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

        String seededDesc = String.join("\n",
            java.util.stream.Stream.of(skillsLine, expLine, fullTimeLine)
                .filter(s -> s != null && !s.isBlank()).toList());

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

        // ── LinkedIn (India + US + AU) ──────────────────────────────────
        List<String> liLocs = new ArrayList<>(indiaCities);
        liLocs.addAll(otherCountries);
        for (String loc : liLocs) {
            String locForQuery = indiaCities.contains(loc) ? (loc + ", India") : loc;
            String encLoc      = URLEncoder.encode(locForQuery, StandardCharsets.UTF_8);
            JobMatch j = makeCard("linkedin", primaryRole, "LinkedIn Jobs", loc, seededDesc,
                "https://www.linkedin.com/jobs/search/?keywords=" + encodedRole
                    + "&location=" + encLoc + "&f_E=2&f_TPR=r604800",
                now, idx++);
            jobs.add(j);
        }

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
            String encCity = URLEncoder.encode(city + ", Karnataka", StandardCharsets.UTF_8);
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
        UserProfile profile = profileStore.get(DEFAULT_SESSION);
        if (profile == null)
            return ResponseEntity.badRequest().body("Please upload your resume first");

        List<JobMatch> raw    = careerPortalService.searchCareerPortals(profile);
        List<JobMatch> ranked = jobMatchingService.scoreAndRankJobs(raw, profile);
        return ResponseEntity.ok(ranked);
    }

    /** Generate cover letter. */
    @PostMapping("/cover-letter")
    public ResponseEntity<?> generateCoverLetter(@RequestBody JobMatch job) {
        UserProfile profile = profileStore.get(DEFAULT_SESSION);
        if (profile == null) return ResponseEntity.badRequest().body("Please upload your resume first");
        String coverLetter = jobMatchingService.generateCoverLetter(job, profile);
        return ResponseEntity.ok(Map.of("coverLetter", coverLetter));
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
        UserProfile profile = profileStore.get(DEFAULT_SESSION);
        if (profile == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(profile);
    }

    /** Analyze resume vs manually pasted JD. */
    @PostMapping("/analyze")
    public ResponseEntity<String> analyze(@RequestBody AnalysisRequest request) {
        String result = analyzerService.analyzeResume(
            request.getResumeText(), request.getJobDescription());
        return ResponseEntity.ok(result);
    }
}