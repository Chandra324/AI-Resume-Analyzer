package AI_Driven.Resume.Analyzer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@DataJpaTest
class MatchServiceTest {

    @Autowired JobRepository jobs;
    @Autowired JobMatchRepository matches;
    @Autowired ResumeRepository resumeRepo;

    EmbeddingService embeddings;
    MatchService service;
    ResumeEntity resume;
    UserProfile profile;

    static final String JAVA_JD = "We need a Java developer with Spring Boot, Kafka and MySQL. 2-4 years of experience. Full-time.";

    @BeforeEach
    void setUp() {
        embeddings = mock(EmbeddingService.class);          // unavailable unless a test says otherwise
        when(embeddings.available()).thenReturn(false);
        when(embeddings.modelId()).thenReturn("test-model");
        service = newService();

        resume = new ResumeEntity();
        resume.setContentHash("resume-hash-1");
        resume.setFileName("asha.pdf");
        resume.setResumeText("Asha - Java developer. Skills: Java, Spring Boot, Kafka, MySQL. 3 years of experience.");
        resume.setProfileJson("{}");
        resume.setExtractorVersion(ResumeService.EXTRACTOR_VERSION);
        resume = resumeRepo.save(resume);

        profile = new UserProfile();
        profile.setResumeText(resume.getResumeText());
        profile.setYearsOfExperience(3);
        profile.setExperienceLevel("junior");
        profile.setLocation("Hyderabad");
        profile.setCurrentRole("Java Developer");
        profile.setTargetRoles(List.of("Java Developer"));
        profile.setSkills(List.of("Java", "Spring Boot", "Kafka", "MySQL"));
    }

    private MatchService newService() {
        MatchService s = new MatchService(jobs, matches, new JobMatchingService(mock(ChatClient.Builder.class)),
            embeddings, new ResumeService(resumeRepo, mock(ProfileService.class)));
        ReflectionTestUtils.setField(s, "semanticMinScore", 30);
        ReflectionTestUtils.setField(s, "maxNewEmbeddings", 60);
        ReflectionTestUtils.setField(s, "candidateCountry", "India");
        return s;
    }

    private JobEntity job(String key, String title, String location, String desc, String workMode) {
        JobEntity j = new JobEntity();
        j.setDedupeKey(JobNormalizer.sha256(key));
        j.setContentHash(JobNormalizer.sha256(title + desc + location));
        j.setSource("test");
        j.setProvider("boards");
        j.setTitle(title);
        j.setCompany("Co " + key);
        j.setLocation(location);
        j.setApplyUrl("https://example.com/" + key);
        j.setDescription(desc);
        j.setWorkMode(workMode);
        j.setMinYears(JobNormalizer.minYears(title, desc));        // what ingest would derive
        j.setPostedAt(Instant.now().minus(Duration.ofDays(1)));
        j.setFirstSeen(Instant.now());
        j.setLastSeen(Instant.now());
        j.setStatus(JobEntity.Status.ACTIVE);
        return jobs.saveAndFlush(j);
    }

    private MatchService.MatchPage all() {
        return service.readPage(resume.getId(), MatchService.Filters.none(), 0, 50);
    }

    @Test
    void relevantJobRanksFirstAndIsExplained() {
        job("py", "Data Scientist", "Hyderabad, India", "Python, Pandas, machine learning, 2-4 years of experience.", "UNKNOWN");
        job("java", "Java Developer", "Hyderabad, India", JAVA_JD, "UNKNOWN");
        service.ensureScored(resume, profile);

        List<JobMatch> items = all().items();
        assertEquals(2, items.size());
        JobMatch top = items.get(0);
        assertEquals("Java Developer", top.getTitle());
        assertTrue(top.getMatchScore() >= 60, "score was " + top.getMatchScore());
        assertTrue(items.get(1).getMatchScore() <= 25);
        assertTrue(top.getMatchedSkills().contains("Java"));
        assertTrue(top.getReason().startsWith("Matches"));
        assertTrue(top.getReason().contains("Hyderabad matches your location"));
        assertEquals("https://example.com/java", top.getApplyUrl());
        assertEquals("Co java", top.getCompany());
        assertEquals(2, top.getMinYears());
        assertTrue(top.getReason().contains("asks 2+ yrs, you have 3"));
    }

    @Test
    void storedScoresAreReusedUntilSomethingRelevantChanges() {
        JobEntity a = job("a", "Java Developer", "Hyderabad, India", JAVA_JD, "UNKNOWN");
        job("b", "Backend Developer", "Pune, India", JAVA_JD, "UNKNOWN");

        MatchService.ScoreStats first = service.ensureScored(resume, profile);
        assertEquals(2, first.scored());
        assertEquals(0, first.reused());

        MatchService.ScoreStats second = service.ensureScored(resume, profile);
        assertEquals(0, second.scored());
        assertEquals(2, second.reused());

        // one job's content changes -> only that one is recomputed
        JobEntity changed = jobs.findById(a.getId()).orElseThrow();
        changed.setDescription(JAVA_JD + " Also Docker.");
        changed.setContentHash(JobNormalizer.sha256("changed"));
        jobs.saveAndFlush(changed);
        MatchService.ScoreStats third = service.ensureScored(resume, profile);
        assertEquals(1, third.scored());
        assertEquals(1, third.reused());

        // the resume changes -> everything is recomputed
        resume.setContentHash("resume-hash-2");
        MatchService.ScoreStats fourth = service.ensureScored(resume, profile);
        assertEquals(2, fourth.scored());
        assertEquals(2, matches.count());                    // rows were updated, not duplicated
    }

    @Test
    void changedScoringConfigurationRecomputesEverything() {
        job("a", "Java Developer", "Hyderabad, India", JAVA_JD, "UNKNOWN");
        service.ensureScored(resume, profile);
        JobMatchEntity row = matches.findAll().get(0);
        row.setConfigVersion("old");
        matches.saveAndFlush(row);
        assertEquals(1, service.ensureScored(resume, profile).scored());
    }

    @Test
    void closedJobsNeverAppear() {
        JobEntity closed = job("c", "Java Developer", "Hyderabad, India", JAVA_JD, "UNKNOWN");
        closed.setStatus(JobEntity.Status.CLOSED);
        closed.setClosedAt(Instant.now());
        jobs.saveAndFlush(closed);
        job("o", "Java Developer", "Pune, India", JAVA_JD, "UNKNOWN");
        service.ensureScored(resume, profile);
        assertEquals(1, all().totalElements());
        assertEquals("Co o", all().items().get(0).getCompany());
    }

    @Test
    void paginationAndFiltersWorkInTheDatabase() {
        for (int i = 0; i < 5; i++) job("j" + i, "Java Developer " + i, "Hyderabad, India", JAVA_JD, i < 2 ? "REMOTE" : "HYBRID");
        job("weak", "Data Scientist", "Pune, India", "Python only.", "UNKNOWN");
        service.ensureScored(resume, profile);

        MatchService.MatchPage p0 = service.readPage(resume.getId(), MatchService.Filters.none(), 0, 2);
        assertEquals(6, p0.totalElements());
        assertEquals(3, p0.totalPages());
        assertEquals(2, p0.items().size());
        MatchService.MatchPage p2 = service.readPage(resume.getId(), MatchService.Filters.none(), 2, 2);
        assertEquals(2, p2.items().size());
        assertEquals("Data Scientist", p2.items().get(1).getTitle());     // lowest score last

        assertEquals(5, service.readPage(resume.getId(), new MatchService.Filters(50, "", "", "", 30), 0, 50).totalElements());
        assertEquals(3, service.readPage(resume.getId(), new MatchService.Filters(0, "hybrid", "", "", 30), 0, 50).items().stream()
            .filter(j -> "HYBRID".equals(j.getWorkMode())).count());
        assertEquals(1, service.readPage(resume.getId(), new MatchService.Filters(0, "", "pune", "", 30), 0, 50).totalElements());
        assertEquals(1, service.readPage(resume.getId(), new MatchService.Filters(0, "", "", "co weak", 30), 0, 50).totalElements());
    }

    @Test
    void postedWithinFilterUsesPostedDateOrFirstSeen() {
        JobEntity old = job("old", "Java Developer", "Hyderabad, India", JAVA_JD, "UNKNOWN");
        old.setPostedAt(Instant.now().minus(Duration.ofDays(40)));
        jobs.saveAndFlush(old);
        job("new", "Java Developer", "Pune, India", JAVA_JD, "UNKNOWN");
        service.ensureScored(resume, profile);
        assertEquals(1, all().totalElements());                                       // default window = 30 days
        assertEquals(2, service.readPage(resume.getId(), new MatchService.Filters(0, "", "", "", 0), 0, 50).totalElements());
    }

    @Test
    void requiredSkillsMissingFromTheResumeAreListedAndLowerTheScore() {
        job("plain", "Java Developer", "Hyderabad, India", JAVA_JD, "UNKNOWN");
        job("heavy", "Java Developer", "Pune, India", JAVA_JD + " Docker and Kubernetes and Terraform experience is required.", "UNKNOWN");
        service.ensureScored(resume, profile);
        List<JobMatch> items = all().items();
        JobMatch plain = items.stream().filter(j -> j.getCompany().equals("Co plain")).findFirst().orElseThrow();
        JobMatch heavy = items.stream().filter(j -> j.getCompany().equals("Co heavy")).findFirst().orElseThrow();
        assertTrue(plain.getMissingRequiredSkills().isEmpty());
        assertTrue(heavy.getMissingRequiredSkills().containsAll(List.of("Docker", "Kubernetes", "Terraform")));
        assertTrue(heavy.getMatchScore() < plain.getMatchScore());
        assertTrue(heavy.getReason().contains("required but not on your resume"));
    }

    @Test
    void remoteRoleClosedToIndiaIsCappedButWorldwideRemoteIsNot() {
        job("de", "Java Developer", "Remote - Germany, Poland", JAVA_JD, "REMOTE");
        job("ww", "Java Developer", "Remote - Worldwide", JAVA_JD, "REMOTE");
        service.ensureScored(resume, profile);
        List<JobMatch> items = all().items();
        JobMatch de = items.stream().filter(j -> j.getCompany().equals("Co de")).findFirst().orElseThrow();
        JobMatch ww = items.stream().filter(j -> j.getCompany().equals("Co ww")).findFirst().orElseThrow();
        assertTrue(de.getMatchScore() <= 20);
        assertTrue(ww.getMatchScore() >= 60);
        assertTrue(de.getReason().contains("not open to candidates in India"));
    }

    @Test
    void onsiteJobAbroadRanksBelowTheSameJobInTheCandidatesCity() {
        job("home", "Java Developer", "Hyderabad, India", JAVA_JD, "ONSITE");
        job("abroad", "Java Developer", "London, United Kingdom", JAVA_JD, "ONSITE");
        service.ensureScored(resume, profile);
        List<JobMatch> items = all().items();
        assertEquals("Co home", items.get(0).getCompany());
        assertTrue(items.get(1).getMatchScore() < items.get(0).getMatchScore() - 15);
        assertTrue(items.get(1).getReason().contains("outside India"));
    }

    @Test
    void overviewSummarisesCompatibilityAndTopSkillGaps() {
        job("a", "Java Developer", "Hyderabad, India", JAVA_JD + " Docker is required.", "UNKNOWN");
        job("b", "Java Developer", "Pune, India", JAVA_JD + " Docker is required.", "UNKNOWN");
        service.ensureScored(resume, profile);
        MatchService.Overview o = service.overview(resume.getId());
        assertTrue(o.compatibilityScore() > 0);
        assertEquals(2, o.activeJobs());
        assertEquals(List.of("Docker"), o.topMissingSkills());
        assertEquals(2, o.goodMatches());
    }

    // ── embeddings ───────────────────────────────────────────────────────────

    private void embeddingsOn() {
        when(embeddings.available()).thenReturn(true);
        when(embeddings.embed(anyString(), anyBoolean())).thenAnswer(inv -> {
            String text = inv.getArgument(0);
            boolean isQuery = inv.getArgument(1);
            return isQuery || text.contains("Java") ? new float[]{1f, 0f} : new float[]{0f, 1f};
        });
    }

    @Test
    void embeddingsAreComputedOnceAndOnlyAdjustTheScoreSlightly() {
        job("a", "Java Developer", "Hyderabad, India", JAVA_JD, "UNKNOWN");
        service.ensureScored(resume, profile);
        int ruleOnly = all().items().get(0).getMatchScore();
        verify(embeddings, never()).embed(anyString(), anyBoolean());

        embeddingsOn();
        MatchService.ScoreStats s = service.ensureScored(resume, profile);      // embedding model now available -> rescored
        assertEquals(1, s.scored());
        assertEquals(1, s.embeddingsComputed());
        JobMatch m = all().items().get(0);
        assertEquals(100, m.getSemanticScore());                                  // identical vectors
        assertTrue(m.getMatchScore() >= ruleOnly && m.getMatchScore() <= ruleOnly + 10);
        verify(embeddings, times(1)).embed(anyString(), eq(true));                // resume vector
        verify(embeddings, times(1)).embed(anyString(), eq(false));               // job vector

        // nothing changed -> no scoring and no model calls at all
        MatchService.ScoreStats again = service.ensureScored(resume, profile);
        assertEquals(0, again.scored());
        verify(embeddings, times(1)).embed(anyString(), eq(true));
        verify(embeddings, times(1)).embed(anyString(), eq(false));

        // job text unchanged but the resume row is re-scored (config bump): stored vectors are reused
        JobMatchEntity row = matches.findAll().get(0);
        row.setConfigVersion("old");
        matches.saveAndFlush(row);
        MatchService fresh = newService();
        fresh.ensureScored(resumeRepo.findById(resume.getId()).orElseThrow(), profile);
        verify(embeddings, times(1)).embed(anyString(), eq(false));               // job vector reused from the database
        verify(embeddings, times(1)).embed(anyString(), eq(true));                // resume vector reused too
    }

    @Test
    void perRequestEmbeddingBudgetLeavesTheRestPendingForTheNextRequest() {
        embeddingsOn();
        ReflectionTestUtils.setField(service, "maxNewEmbeddings", 1);
        job("a", "Java Developer", "Hyderabad, India", JAVA_JD, "UNKNOWN");
        job("b", "Java Backend Developer", "Pune, India", JAVA_JD, "UNKNOWN");

        MatchService.ScoreStats first = service.ensureScored(resume, profile);
        assertEquals(1, first.embeddingsComputed());
        assertEquals(1, matches.findAll().stream().filter(JobMatchEntity::isSemanticPending).count());

        MatchService.ScoreStats second = service.ensureScored(resume, profile);
        assertEquals(1, second.scored());                                          // only the pending one
        assertEquals(1, second.embeddingsComputed());
        assertEquals(0, matches.findAll().stream().filter(JobMatchEntity::isSemanticPending).count());
    }

    @Test
    void embeddingFailureFallsBackToRuleScores() {
        when(embeddings.available()).thenReturn(true);
        when(embeddings.embed(anyString(), anyBoolean())).thenReturn(null);       // model down
        job("a", "Java Developer", "Hyderabad, India", JAVA_JD, "UNKNOWN");
        service.ensureScored(resume, profile);
        JobMatch m = all().items().get(0);
        assertNull(m.getSemanticScore());
        assertTrue(m.getMatchScore() >= 60);
    }
}
