package AI_Driven.Resume.Analyzer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Whole application (real database and services), with the LLM and the network-bound provider mocked. */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:analyze-it;DB_CLOSE_DELAY=-1",
    "sync.enabled=false",
    "match.embeddings.enabled=false"})
@AutoConfigureMockMvc
class AnalyzeControllerIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JobRepository jobs;
    @Autowired JobMatchRepository matches;
    @Autowired ResumeRepository resumes;

    @MockitoBean ProfileService profileService;
    @MockitoBean BoardsJobProvider boardsProvider;      // would call ~60 company boards

    private static final String RESUME = "Asha Rao\nJava developer\nSkills: Java, Spring Boot, Kafka, MySQL\n3 years of experience. Hyderabad.";

    @BeforeEach
    void setUp() {
        matches.deleteAll();
        jobs.deleteAll();
        resumes.deleteAll();
        reset(profileService);
        UserProfile p = new UserProfile();
        p.setFullName("Asha Rao");
        p.setCurrentRole("Java developer");
        p.setSummary("Java developer with three years of experience.");
        p.setSkills(List.of("Java", "Spring Boot", "Kafka", "MySQL"));
        p.setTargetRoles(List.of("Java Developer"));
        p.setYearsOfExperience(3);
        p.setExperienceLevel("junior");
        p.setLocation("Hyderabad");
        p.setProjects(List.of("Order service"));
        when(profileService.buildProfile(anyString())).thenReturn(p);

        seed("java", "Java Developer", "Hyderabad, India", JobEntity.Status.ACTIVE,
            "Java, Spring Boot, Kafka and MySQL. 2-4 years of experience. Docker is required.");
        seed("py", "Data Scientist", "Pune, India", JobEntity.Status.ACTIVE, "Python, pandas, machine learning.");
        seed("old", "Java Developer", "Chennai, India", JobEntity.Status.CLOSED, "Java, Spring Boot, Kafka.");
    }

    private void seed(String key, String title, String loc, JobEntity.Status status, String desc) {
        JobEntity j = new JobEntity();
        j.setDedupeKey(JobNormalizer.sha256(key));
        j.setContentHash(JobNormalizer.sha256(desc));
        j.setSource("career-portal");
        j.setProvider("boards");
        j.setTitle(title);
        j.setCompany("Co " + key);
        j.setLocation(loc);
        j.setApplyUrl("https://careers.example.com/" + key);
        j.setDescription(desc);
        j.setWorkMode("UNKNOWN");
        j.setMinYears(null);
        j.setPostedAt(Instant.now().minus(Duration.ofHours(5)));
        j.setFirstSeen(Instant.now());
        j.setLastSeen(Instant.now());
        j.setStatus(status);
        if (status == JobEntity.Status.CLOSED) j.setClosedAt(Instant.now());
        jobs.saveAndFlush(j);
    }

    private MockMultipartFile file() {
        return new MockMultipartFile("file", "asha.txt", "text/plain", RESUME.getBytes());
    }

    @Test
    void uploadAnalyzeAndViewResultsInOneCall() throws Exception {
        mvc.perform(multipart("/api/v1/app/analyze").file(file()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.resume.fileName").value("asha.txt"))
            .andExpect(jsonPath("$.resume.profileFromCache").value(false))
            .andExpect(jsonPath("$.resume.profile.skills", hasItem("Kafka")))
            .andExpect(jsonPath("$.resume.profile.projects[0]").value("Order service"))
            .andExpect(jsonPath("$.resume.profile.resumeText").doesNotExist())
            .andExpect(jsonPath("$.analysis.compatibilityScore", greaterThan(0)))
            .andExpect(jsonPath("$.analysis.topMissingSkills", contains("Docker")))
            .andExpect(jsonPath("$.sync.activeJobs").value(2))
            .andExpect(jsonPath("$.jobs.totalElements").value(1))
            .andExpect(jsonPath("$.jobs.items[0].title").value("Java Developer"))
            .andExpect(jsonPath("$.jobs.items[0].company").value("Co java"))
            .andExpect(jsonPath("$.jobs.items[0].applyUrl").value("https://careers.example.com/java"))
            .andExpect(jsonPath("$.jobs.items[0].matchedSkills", hasItem("Spring Boot")))
            .andExpect(jsonPath("$.jobs.items[0].missingRequiredSkills", contains("Docker")))
            .andExpect(jsonPath("$.jobs.items[0].reason", startsWith("Matches")))
            .andExpect(jsonPath("$.jobs.items[0].postedDate", not(emptyString())))
            .andExpect(jsonPath("$.jobs.items[0].status").value("ACTIVE"))
            .andExpect(jsonPath("$.notes", hasItem(containsString("Semantic matching is off"))));
    }

    @Test
    void secondAnalyzeOfTheSameResumeDoesNotCallTheModelOrRescore() throws Exception {
        mvc.perform(multipart("/api/v1/app/analyze").file(file())).andExpect(status().isOk());
        mvc.perform(multipart("/api/v1/app/analyze").file(file()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.resume.profileFromCache").value(true))
            .andExpect(jsonPath("$.scoring.scored").value(0))
            .andExpect(jsonPath("$.scoring.reused").value(2));
        verify(profileService, times(1)).buildProfile(anyString());
        // no file at all -> the most recently used resume is analysed again
        mvc.perform(post("/api/v1/app/analyze")).andExpect(status().isOk())
            .andExpect(jsonPath("$.resume.profileFromCache").value(true));
        verify(profileService, times(1)).buildProfile(anyString());
    }

    @Test
    void matchesCanBePagedAndFilteredForAStoredResume() throws Exception {
        mvc.perform(multipart("/api/v1/app/analyze").file(file())).andExpect(status().isOk());
        Long id = resumes.findAll().get(0).getId();
        mvc.perform(get("/api/v1/app/resumes/" + id + "/matches").param("minScore", "50"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.jobs.totalElements").value(1))
            .andExpect(jsonPath("$.jobs.items[0].title").value("Java Developer"));
        // the unrelated Data Scientist job scores 0 and is no longer listed: only one job is left to page through
        mvc.perform(get("/api/v1/app/resumes/" + id + "/matches").param("size", "1").param("page", "0"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.jobs.items", hasSize(1)))
            .andExpect(jsonPath("$.jobs.items[0].title").value("Java Developer"))
            .andExpect(jsonPath("$.jobs.totalPages").value(1));
        mvc.perform(get("/api/v1/app/resumes/999999/matches")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/app/resumes")).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].fileName").value("asha.txt"));
    }

    @Test
    void badInputGetsAReadableClientError() throws Exception {
        mvc.perform(post("/api/v1/app/analyze"))                       // no resume stored, none supplied
            .andExpect(status().isBadRequest())
            .andExpect(content().string(containsString("Upload a resume first")));
        mvc.perform(multipart("/api/v1/app/analyze").file(new MockMultipartFile("file", "x.exe", "application/octet-stream", new byte[]{1, 2, 3})))
            .andExpect(status().isBadRequest());
    }

    @Test
    void syncEndpointsReportProvidersAndNeverCallUnconfiguredOnes() throws Exception {
        mvc.perform(post("/api/v1/app/sync").param("force", "true"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.providers[?(@.provider=='jsearch')].status", contains("SKIPPED")))
            .andExpect(jsonPath("$.providers[?(@.provider=='jooble')].status", contains("SKIPPED")))
            .andExpect(jsonPath("$.providers[?(@.provider=='adzuna')].status", contains("SKIPPED")));
        mvc.perform(get("/api/v1/app/sync/status"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.activeJobs").value(2))
            .andExpect(jsonPath("$.running").value(false))
            .andExpect(jsonPath("$.providers[?(@.provider=='jsearch')].configured", contains(false)));
    }

    @Test
    void existingEndpointsStillWorkAndNowReuseTheStoredProfile() throws Exception {
        mvc.perform(post("/api/v1/resume/upload").contentType("application/json")
                .content("{\"resumeText\":\"" + RESUME.replace("\n", "\\n") + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.fullName").value("Asha Rao"));
        mvc.perform(post("/api/v1/resume/upload").contentType("application/json")
                .content("{\"resumeText\":\"" + RESUME.replace("\n", "\\n") + "\"}"))
            .andExpect(status().isOk());
        verify(profileService, times(1)).buildProfile(anyString());      // second upload came from the store
        mvc.perform(get("/api/v1/resume/profile")).andExpect(status().isOk())
            .andExpect(jsonPath("$.skills", hasItem("Java")));
        mvc.perform(post("/api/v1/resume/upload").contentType("application/json").content("{}"))
            .andExpect(status().isBadRequest());
    }
}
