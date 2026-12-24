package AI_Driven.Resume.Analyzer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Upload -> Analyze -> View results, in one call, on top of the stored resumes and the synchronised job store.
 * The older /api/v1/resume/* endpoints are unchanged.
 */
@RestController
@RequestMapping("/api/v1/app")
public class AnalyzeController {

    private static final Logger log = LoggerFactory.getLogger(AnalyzeController.class);

    public record ResumeInfo(Long id, String fileName, boolean profileFromCache, Instant lastUpdated, UserProfile profile) {}

    public record SyncInfo(Instant lastSyncAt, boolean syncRunning, long activeJobs) {}

    public record AnalyzeResponse(ResumeInfo resume, MatchService.Overview analysis, SyncInfo sync,
                                  MatchService.MatchPage jobs, MatchService.ScoreStats scoring, List<String> notes) {}

    private final ResumeService resumes;
    private final ResumeFileParser fileParser;
    private final MatchService matcher;
    private final JobSyncService sync;
    private final EmbeddingService embeddings;

    public AnalyzeController(ResumeService resumes, ResumeFileParser fileParser, MatchService matcher,
                             JobSyncService sync, EmbeddingService embeddings) {
        this.resumes = resumes;
        this.fileParser = fileParser;
        this.matcher = matcher;
        this.sync = sync;
        this.embeddings = embeddings;
    }

    /**
     * The one-click flow. Provide a resume as multipart {@code file} (PDF/DOCX/TXT), or {@code resumeText},
     * or {@code resumeId} of a stored one; with none of these the most recently used resume is analysed again.
     * Unchanged resumes are not sent to the LLM again.
     */
    @PostMapping("/analyze")
    public AnalyzeResponse analyze(@RequestParam(value = "file", required = false) MultipartFile file,
                                   @RequestParam(value = "resumeText", required = false) String resumeText,
                                   @RequestParam(value = "resumeId", required = false) Long resumeId,
                                   @RequestParam(value = "minScore", defaultValue = "0") int minScore,
                                   @RequestParam(value = "workMode", defaultValue = "") String workMode,
                                   @RequestParam(value = "location", defaultValue = "") String location,
                                   @RequestParam(value = "company", defaultValue = "") String company,
                                   @RequestParam(value = "postedWithinDays", defaultValue = "30") int postedWithinDays,
                                   @RequestParam(value = "page", defaultValue = "0") int page,
                                   @RequestParam(value = "size", defaultValue = "20") int size) {
        ResumeService.Result r = resolve(file, resumeText, resumeId);
        MatchService.Filters f = new MatchService.Filters(minScore, workMode, location, company, postedWithinDays);
        return respond(r, f, page, size);
    }

    /** Another page / other filters for a stored resume (no re-extraction; cached scores are reused). */
    @GetMapping("/resumes/{id}/matches")
    public AnalyzeResponse matches(@PathVariable Long id,
                                   @RequestParam(value = "minScore", defaultValue = "0") int minScore,
                                   @RequestParam(value = "workMode", defaultValue = "") String workMode,
                                   @RequestParam(value = "location", defaultValue = "") String location,
                                   @RequestParam(value = "company", defaultValue = "") String company,
                                   @RequestParam(value = "postedWithinDays", defaultValue = "30") int postedWithinDays,
                                   @RequestParam(value = "page", defaultValue = "0") int page,
                                   @RequestParam(value = "size", defaultValue = "20") int size) {
        ResumeService.Result r = resumes.find(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No resume with id " + id));
        return respond(r, new MatchService.Filters(minScore, workMode, location, company, postedWithinDays), page, size);
    }

    /** Adds a skill the user typed; jobs are scored again on the next read. */
    @PostMapping("/resumes/{id}/skills")
    public void addSkill(@PathVariable Long id, @RequestParam("skill") String skill) {
        resumes.addSkill(stored(id), skill);
        matcher.forget(id);
    }

    @DeleteMapping("/resumes/{id}/skills")
    public void removeSkill(@PathVariable Long id, @RequestParam("skill") String skill) {
        resumes.removeSkill(stored(id), skill);
        matcher.forget(id);
    }

    private ResumeEntity stored(Long id) {
        return resumes.find(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No resume with id " + id))
            .resume();
    }

    @GetMapping("/resumes")
    public List<Map<String, Object>> listResumes() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ResumeEntity r : resumes.recent())
            out.add(Map.of("id", r.getId(), "fileName", r.getFileName() == null ? "" : r.getFileName(),
                "lastUsedAt", String.valueOf(r.getLastUsedAt()), "createdAt", String.valueOf(r.getCreatedAt())));
        return out;
    }

    /** Manual synchronisation. {@code force=true} skips the interval for providers that are not quota-limited. */
    @PostMapping("/sync")
    public JobSyncService.SyncReport runSync(@RequestParam(value = "force", defaultValue = "false") boolean force,
                                             @RequestParam(value = "provider", required = false) String provider) {
        return sync.runSync(force, provider);
    }

    @GetMapping("/sync/status")
    public JobSyncService.Status syncStatus() {
        return sync.status();
    }

    // ── internals ────────────────────────────────────────────────────────────

    private ResumeService.Result resolve(MultipartFile file, String resumeText, Long resumeId) {
        if (resumeId != null)
            return resumes.find(resumeId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No resume with id " + resumeId));
        if (file != null && !file.isEmpty()) {
            String text;
            try {
                text = fileParser.extractText(file);
            } catch (IllegalArgumentException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalArgumentException("Could not read file: " + e.getMessage());
            }
            if (text == null || text.isBlank())
                throw new IllegalArgumentException("No text found in the file (scanned PDFs are not supported).");
            return resumes.getOrCreate(text, file.getOriginalFilename());
        }
        if (resumeText != null && !resumeText.isBlank()) return resumes.getOrCreate(resumeText, null);
        return resumes.latest().orElseThrow(() ->
            new IllegalArgumentException("Upload a resume first (multipart field 'file', or 'resumeText')."));
    }

    private AnalyzeResponse respond(ResumeService.Result r, MatchService.Filters f, int page, int size) {
        MatchService.ScoreStats stats = matcher.ensureScored(r.resume(), r.profile());
        MatchService.MatchPage jobs = matcher.readPage(r.resume().getId(), f, page, size);
        MatchService.Overview overview = matcher.overview(r.resume().getId());

        JobSyncService.Status st = sync.status();
        List<String> notes = new ArrayList<>();
        if (st.activeJobs() == 0) {
            boolean started = st.enabled() && sync.triggerAsync();
            notes.add(started || st.running()
                ? "The job store is empty: the first synchronisation is running now. Analyze again in a minute or two."
                : "The job store is empty. Run POST /api/v1/app/sync to fetch jobs.");
        } else if (st.lastSyncAt() != null && Duration.between(st.lastSyncAt(), Instant.now()).toHours() >= 24) {
            notes.add("Job data is more than 24 hours old. Run POST /api/v1/app/sync (or check /sync/status for provider errors).");
        }
        if (!stats.embeddingsAvailable())
            notes.add("Semantic matching is off (embedding model unavailable): scores use exact/alias skill matching only. "
                + "Run: ollama pull " + embeddings.modelId());
        if (r.resume().isDegraded())
            notes.add("The AI could not parse this resume cleanly; skills come from the built-in vocabulary only. It will be retried next time.");

        if (r.profile().getUserSkills() != null)
            for (String s : r.profile().getUserSkills()) {
                long n = matcher.countMentioning(s);
                notes.add(n == 0 ? "No open job in the store mentions " + s + "."
                    : n + " open job(s) mention " + s + ". The filters and your experience range still apply.");
            }

        UserProfile shown = new UserProfile();                // do not send the whole resume text back
        UserProfile p = r.profile();
        shown.setFullName(p.getFullName());
        shown.setCurrentRole(p.getCurrentRole());
        shown.setExperienceLevel(p.getExperienceLevel());
        shown.setYearsOfExperience(p.getYearsOfExperience());
        shown.setExperienceMonths(p.getExperienceMonths());
        shown.setSkills(p.getSkills());
        shown.setUserSkills(p.getUserSkills());
        shown.setTargetRoles(p.getTargetRoles());
        shown.setLocation(p.getLocation());
        shown.setSummary(p.getSummary());
        shown.setProjects(p.getProjects());

        ResumeEntity re = r.resume();
        return new AnalyzeResponse(
            new ResumeInfo(re.getId(), re.getFileName(), r.cached(), re.getUpdatedAt(), shown),
            overview, new SyncInfo(st.lastSyncAt(), st.running(), st.activeJobs()), jobs, stats, notes);
    }

    // ── errors ───────────────────────────────────────────────────────────────

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<String> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(e.getMessage());
    }

    @ExceptionHandler(JobSyncService.SyncBusyException.class)
    public ResponseEntity<String> busy(JobSyncService.SyncBusyException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<String> failure(RuntimeException e) {
        if (e instanceof ResponseStatusException rse)
            return ResponseEntity.status(rse.getStatusCode()).body(rse.getReason());
        log.error("Request failed", e);
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
            .body("Request failed (is Ollama running with the configured model?): " + e.getMessage());
    }
}
