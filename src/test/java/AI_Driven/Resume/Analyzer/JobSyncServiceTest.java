package AI_Driven.Resume.Analyzer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DataJpaTest
class JobSyncServiceTest {

    /** A provider whose answers the test controls. */
    static class FakeProvider implements JobProvider {
        final String name; final int priority; final boolean full; final boolean quota;
        boolean enabled = true;
        Duration interval = Duration.ZERO;
        List<JobMatch> next = new ArrayList<>();
        RuntimeException toThrow;
        int calls = 0;
        CountDownLatch started, release;

        FakeProvider(String name, int priority, boolean full, boolean quota) {
            this.name = name; this.priority = priority; this.full = full; this.quota = quota;
        }
        @Override public String name() { return name; }
        @Override public boolean enabled() { return enabled; }
        @Override public int priority() { return priority; }
        @Override public Duration minInterval() { return interval; }
        @Override public boolean quotaLimited() { return quota; }
        @Override public boolean fullListing() { return full; }
        @Override public List<JobMatch> fetch(List<String> queries) throws Exception {
            calls++;
            if (started != null) { started.countDown(); release.await(10, TimeUnit.SECONDS); }
            if (toThrow != null) throw toThrow;
            return new ArrayList<>(next);
        }
    }

    @Autowired JobRepository jobs;
    @Autowired JobMatchRepository matches;
    @Autowired SyncStateRepository states;
    @Autowired ResumeRepository resumeRepo;
    @Autowired PlatformTransactionManager txm;

    FakeProvider boards, api;
    JobSyncService svc;

    @BeforeEach
    void setUp() {
        boards = new FakeProvider("boards", 3, true, false);
        api = new FakeProvider("api", 1, false, true);
        JobSearchService queryBuilder = mock(JobSearchService.class);
        when(queryBuilder.buildQueries(org.mockito.ArgumentMatchers.any())).thenReturn(List.of("Java Developer"));
        svc = new JobSyncService(List.of(boards, api), jobs, matches, states,
            new ResumeService(resumeRepo, mock(ProfileService.class)), queryBuilder, new TransactionTemplate(txm));
        ReflectionTestUtils.setField(svc, "enabled", true);
        ReflectionTestUtils.setField(svc, "expireDays", 14);
        ReflectionTestUtils.setField(svc, "boardMissLimit", 2);
        ReflectionTestUtils.setField(svc, "purgeDays", 90);
        ReflectionTestUtils.setField(svc, "maxQueries", 3);
        ReflectionTestUtils.setField(svc, "defaultQueries", "Java Developer");
    }

    private static JobMatch job(String title, String desc, String url) {
        JobMatch j = new JobMatch();
        j.setSource("test");
        j.setTitle(title);
        j.setCompany("Acme");
        j.setLocation("Hyderabad, India");
        j.setJobDescription(desc);
        j.setApplyUrl(url);
        j.setPostedDate("2026-12-01T10:00:00Z");
        return j;
    }

    private static void tick() {
        try { Thread.sleep(15); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private JobEntity only() {
        List<JobEntity> all = jobs.findAll();
        assertEquals(1, all.size());
        return all.get(0);
    }

    private JobSyncService.ProviderReport report(JobSyncService.SyncReport r, String provider) {
        return r.providers().stream().filter(p -> p.provider().equals(provider)).findFirst().orElseThrow();
    }

    @Test
    void searchResultsAreStoredWithoutTakingOverSyncedJobs() {
        boards.next = List.of(job("Java Developer", "Spring Boot", "http://c/1"));
        svc.runSync(true, "boards");

        assertEquals(0, svc.saveSearchResults(List.of(job("Java Developer", "longer text from a search", "http://l/1"))));
        assertEquals("boards", only().getProvider());
        assertEquals("Spring Boot", only().getDescription());

        assertEquals(1, svc.saveSearchResults(List.of(job("Kafka Engineer", "Kafka and Java", "http://l/2"))));
        svc.saveSearchResults(List.of(job("Kafka Engineer", "", "http://l/2")));   // seen again, no description
        JobEntity found = jobs.findAll().stream().filter(e -> "search".equals(e.getProvider())).findFirst().orElseThrow();
        assertEquals("Kafka and Java", found.getDescription());

        boards.next = List.of(job("Kafka Engineer", "Kafka and Java", "http://c/2"));
        tick(); svc.runSync(true, "boards");
        assertTrue(jobs.findAll().stream().anyMatch(e -> e.getTitle().equals("Kafka Engineer") && "boards".equals(e.getProvider())));
    }

    @Test
    void repeatedSyncUpdatesInsteadOfDuplicating() {
        boards.next = List.of(job("Java Developer", "Spring Boot", "http://c/1"));
        JobSyncService.ProviderReport first = report(svc.runSync(true, "boards"), "boards");
        assertEquals(1, first.inserted());
        tick();
        JobSyncService.ProviderReport second = report(svc.runSync(true, "boards"), "boards");
        assertEquals(0, second.inserted());
        assertEquals(0, second.updated());
        assertEquals(1, jobs.count());
    }

    @Test
    void changedPostingIsUpdatedInPlace() {
        boards.next = List.of(job("Java Developer", "Spring Boot", "http://c/1"));
        svc.runSync(true, "boards");
        JobEntity first = only();
        Long beforeId = first.getId();
        String beforeHash = first.getContentHash();
        tick();
        boards.next = List.of(job("Java Developer", "Spring Boot and Kafka, 3+ years of experience", "http://c/1"));
        JobSyncService.ProviderReport r = report(svc.runSync(true, "boards"), "boards");
        assertEquals(1, r.updated());
        assertEquals(0, r.inserted());
        JobEntity after = only();
        assertEquals(beforeId, after.getId());
        assertNotEquals(beforeHash, after.getContentHash());
        assertTrue(after.getDescription().contains("Kafka"));
        assertEquals(3, after.getMinYears());
        assertNotNull(after.getPostedAt());
    }

    @Test
    void jobMissingFromACompleteListingIsClosedAfterTwoSyncsAndReopenedWhenItReturns() {
        boards.next = List.of(job("Java Developer", "a", "http://c/1"), job("Kafka Engineer", "b", "http://c/2"));
        svc.runSync(true, "boards");
        boards.next = List.of(job("Java Developer", "a", "http://c/1"));
        tick(); svc.runSync(true, "boards");
        assertEquals(2, jobs.countByStatus(JobEntity.Status.ACTIVE));        // one miss is not enough
        tick(); JobSyncService.ProviderReport r = report(svc.runSync(true, "boards"), "boards");
        assertEquals(1, r.closed());
        assertEquals(1, jobs.countByStatus(JobEntity.Status.ACTIVE));
        assertEquals(1, jobs.countByStatus(JobEntity.Status.CLOSED));

        boards.next = List.of(job("Java Developer", "a", "http://c/1"), job("Kafka Engineer", "b", "http://c/2"));
        tick(); svc.runSync(true, "boards");
        assertEquals(2, jobs.countByStatus(JobEntity.Status.ACTIVE));
        assertEquals(0, jobs.countByStatus(JobEntity.Status.CLOSED));
    }

    @Test
    void anEmptyAnswerFromACompleteListingDoesNotCloseEverything() {
        boards.next = List.of(job("Java Developer", "a", "http://c/1"));
        svc.runSync(true, "boards");
        boards.next = List.of();
        for (int i = 0; i < 3; i++) { tick(); svc.runSync(true, "boards"); }
        assertEquals(1, jobs.countByStatus(JobEntity.Status.ACTIVE));
    }

    @Test
    void jobsNobodyHasListedForTooLongAreClosedByAge() {
        api.next = List.of(job("Java Developer", "a", "http://agg/1"));
        svc.runSync(false, "api");
        JobEntity e = only();
        e.setLastSeen(Instant.now().minus(Duration.ofDays(20)));
        jobs.saveAndFlush(e);
        svc.runSync(false, "boards");                     // housekeeping runs on every sync
        assertEquals(JobEntity.Status.CLOSED, only().getStatus());
        assertNotNull(only().getClosedAt());
    }

    @Test
    void theMoreDirectProviderOwnsTheRecordAndALowerOneDoesNotOverwriteIt() {
        api.next = List.of(job("Java Developer", "from aggregator", "http://agg/1"));
        svc.runSync(false, "api");
        assertEquals("http://agg/1", only().getApplyUrl());

        boards.next = List.of(job("Java Developer", "from company", "http://company/1"));
        svc.runSync(true, "boards");
        assertEquals(1, jobs.count());
        assertEquals("http://company/1", only().getApplyUrl());
        assertEquals("boards", only().getProvider());

        tick();
        svc.runSync(false, "api");                         // the aggregator lists it again with its own link
        assertEquals("http://company/1", only().getApplyUrl());
        assertEquals("boards", only().getProvider());
        assertEquals(1, jobs.count());
    }

    @Test
    void rateLimitedProviderBacksOffAndIsNotCalledAgainEvenWithForce() {
        api.toThrow = new JobProvider.RateLimitedException("HTTP 429", Duration.ofHours(2));
        JobSyncService.ProviderReport r = report(svc.runSync(false, "api"), "api");
        assertEquals("RATE_LIMITED", r.status());
        SyncStateEntity st = states.findById("api").orElseThrow();
        assertEquals("RATE_LIMITED", st.getLastStatus());
        assertTrue(st.getNextAllowedAt().isAfter(Instant.now().plus(Duration.ofMinutes(90))));

        api.toThrow = null;
        assertEquals("SKIPPED", report(svc.runSync(true, "api"), "api").status());
        assertEquals(1, api.calls);
    }

    @Test
    void oneFailingProviderDoesNotStopTheOthers() {
        api.toThrow = new IllegalStateException("boom");
        boards.next = List.of(job("Java Developer", "a", "http://c/1"));
        JobSyncService.SyncReport r = svc.runSync(false, null);
        assertEquals("FAILED", report(r, "api").status());
        assertEquals("OK", report(r, "boards").status());
        assertEquals(1, jobs.count());
        assertEquals("FAILED", states.findById("api").orElseThrow().getLastStatus());
    }

    @Test
    void minimumIntervalIsRespectedAndForceOnlyBypassesNonQuotaProviders() {
        boards.interval = Duration.ofHours(1);
        api.interval = Duration.ofHours(1);
        svc.runSync(false, null);
        assertEquals(1, boards.calls);
        assertEquals(1, api.calls);

        JobSyncService.SyncReport again = svc.runSync(false, null);
        assertEquals("SKIPPED", report(again, "boards").status());
        assertEquals("SKIPPED", report(again, "api").status());

        JobSyncService.SyncReport forced = svc.runSync(true, null);
        assertEquals("OK", report(forced, "boards").status());          // company boards: no quota
        assertEquals("SKIPPED", report(forced, "api").status());        // quota-limited API: never bypassed
    }

    @Test
    void providerWithoutCredentialsIsSkippedNotCalled() {
        api.enabled = false;
        JobSyncService.ProviderReport r = report(svc.runSync(false, "api"), "api");
        assertEquals("SKIPPED", r.status());
        assertEquals(0, api.calls);
    }

    @Test
    void statusShowsLastSyncTimeAndCounts() {
        assertNull(svc.status().lastSyncAt());
        boards.next = List.of(job("Java Developer", "a", "http://c/1"));
        svc.runSync(false, "boards");
        JobSyncService.Status st = svc.status();
        assertNotNull(st.lastSyncAt());
        assertEquals(1, st.activeJobs());
        assertFalse(st.running());
    }

    // The sync runs on another thread, which commits on its own: run this test outside the test transaction
    // and clean up what that thread wrote, so it cannot leak into other tests.
    @Test
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void aSecondSyncWhileOneIsRunningIsRejected() throws Exception {
        boards.started = new CountDownLatch(1);
        boards.release = new CountDownLatch(1);
        Thread t = new Thread(() -> svc.runSync(false, "boards"));
        t.start();
        assertTrue(boards.started.await(10, TimeUnit.SECONDS));
        try {
            assertThrows(JobSyncService.SyncBusyException.class, () -> svc.runSync(false, null));
            assertTrue(svc.isRunning());
        } finally {
            boards.release.countDown();
            t.join(10_000);
            states.deleteAll();
            jobs.deleteAll();
        }
    }
}
