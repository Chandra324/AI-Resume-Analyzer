package AI_Driven.Resume.Analyzer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Keeps the local job store up to date in the background:
 * - runs every {@code sync.interval-ms}, each provider only when its own minimum interval has passed;
 * - upserts (never duplicates), detects changed postings, reopens/closes jobs, records the last sync time;
 * - can be triggered manually (POST /api/v1/app/sync).
 */
@Service
public class JobSyncService {

    private static final Logger log = LoggerFactory.getLogger(JobSyncService.class);

    /** What happened to one provider in one run. */
    public record ProviderReport(String provider, String status, String message,
                                 int fetched, int inserted, int updated, int closed) {}

    public record SyncReport(Instant startedAt, Instant finishedAt, List<ProviderReport> providers,
                             int closedByAge, int purged) {}

    /** Another sync is already running. */
    public static class SyncBusyException extends RuntimeException {
        public SyncBusyException() { super("A synchronisation is already running"); }
    }

    private final List<JobProvider> providers;
    private final JobRepository jobs;
    private final JobMatchRepository matches;
    private final SyncStateRepository states;
    private final ResumeService resumes;
    private final JobSearchService queryBuilder;
    private final TransactionTemplate tx;

    @Value("${sync.enabled:true}") private boolean enabled;
    @Value("${sync.expire-days:14}") private int expireDays;
    @Value("${sync.board-miss-limit:2}") private int boardMissLimit;
    @Value("${sync.purge-days:90}") private int purgeDays;
    @Value("${sync.max-queries-per-provider:3}") private int maxQueries;
    @Value("${sync.default-queries:Java Developer,Spring Boot Developer,Backend Developer}") private String defaultQueries;

    private final ReentrantLock lock = new ReentrantLock();

    public JobSyncService(List<JobProvider> providers, JobRepository jobs, JobMatchRepository matches,
                          SyncStateRepository states, ResumeService resumes, JobSearchService queryBuilder,
                          TransactionTemplate tx) {
        this.providers = providers;
        this.jobs = jobs;
        this.matches = matches;
        this.states = states;
        this.resumes = resumes;
        this.queryBuilder = queryBuilder;
        this.tx = tx;
    }

    public boolean isRunning() { return lock.isLocked(); }

    // ── scheduling ───────────────────────────────────────────────────────────

    @Scheduled(initialDelayString = "${sync.initial-delay-ms:20000}", fixedDelayString = "${sync.interval-ms:3600000}")
    public void scheduledSync() {
        if (!enabled) return;
        try {
            runSync(false, null);
        } catch (SyncBusyException busy) {
            log.info("Scheduled sync skipped: another sync is running");
        } catch (Exception e) {
            log.error("Scheduled sync failed: {}", e.toString());
        }
    }

    /** Starts a sync on a background thread (used when the store is empty). Returns false if one is running. */
    public boolean triggerAsync() {
        if (lock.isLocked()) return false;
        Thread t = new Thread(() -> {
            try { runSync(false, null); } catch (Exception e) { log.warn("Background sync: {}", e.toString()); }
        }, "job-sync-manual");
        t.setDaemon(true);
        t.start();
        return true;
    }

    // ── the sync itself ──────────────────────────────────────────────────────

    /**
     * @param force        bypass the minimum interval, but only for providers that are not quota-limited
     * @param onlyProvider run just this provider (null = all)
     */
    public SyncReport runSync(boolean force, String onlyProvider) {
        if (!lock.tryLock()) throw new SyncBusyException();
        Instant started = Instant.now();
        try {
            List<String> queries = buildQueries();
            List<ProviderReport> reports = new ArrayList<>();
            for (JobProvider p : providers) {
                if (onlyProvider != null && !onlyProvider.equalsIgnoreCase(p.name())) continue;
                reports.add(syncProvider(p, queries, force));
            }
            Instant now = Instant.now();
            int byAge = jobs.closeStale(now.minus(Duration.ofDays(expireDays)), now,
                JobEntity.Status.ACTIVE, JobEntity.Status.CLOSED);
            Instant purgeBefore = now.minus(Duration.ofDays(purgeDays));
            int purged = tx.execute(s -> {
                matches.deleteForPurgedJobs(purgeBefore, JobEntity.Status.CLOSED);
                return jobs.purgeClosed(purgeBefore, JobEntity.Status.CLOSED);
            });
            if (byAge > 0 || purged > 0) log.info("Sync housekeeping: {} closed by age, {} purged", byAge, purged);
            return new SyncReport(started, Instant.now(), reports, byAge, purged);
        } finally {
            lock.unlock();
        }
    }

    private ProviderReport syncProvider(JobProvider p, List<String> queries, boolean force) {
        String name = p.name();
        if (!p.enabled())
            return new ProviderReport(name, "SKIPPED", "not configured (no credentials)", 0, 0, 0, 0);

        SyncStateEntity st = states.findById(name).orElseGet(() -> {
            SyncStateEntity s = new SyncStateEntity();
            s.setProvider(name);
            return s;
        });
        Instant now = Instant.now();
        boolean mayBypass = force && !p.quotaLimited();
        if (st.getNextAllowedAt() != null && now.isBefore(st.getNextAllowedAt()) && !mayBypass)
            return new ProviderReport(name, "SKIPPED", "next call allowed at " + st.getNextAllowedAt()
                + (st.getLastStatus() != null && !"OK".equals(st.getLastStatus()) ? " (last: " + st.getLastStatus() + ")" : ""),
                0, 0, 0, 0);

        List<String> qs = queries.subList(0, Math.min(maxQueries, queries.size()));
        Instant runStart = Instant.now();
        st.setLastRunAt(runStart);
        try {
            List<JobMatch> fetched = p.fetch(qs);
            int[] counts = tx.execute(s -> ingest(p, fetched, runStart));      // {inserted, updated, closed}
            st.setLastStatus("OK");
            st.setLastError(null);
            st.setLastSuccessAt(Instant.now());
            st.setLastFetched(fetched.size());
            st.setLastInserted(counts[0]);
            st.setLastUpdated(counts[1]);
            st.setLastClosed(counts[2]);
            st.setNextAllowedAt(runStart.plus(p.minInterval()));
            states.save(st);
            log.info("Sync {}: fetched={} new={} updated={} closed={}", name, fetched.size(), counts[0], counts[1], counts[2]);
            return new ProviderReport(name, "OK", null, fetched.size(), counts[0], counts[1], counts[2]);
        } catch (JobProvider.RateLimitedException rl) {
            Duration wait = rl.retryAfter() != null ? rl.retryAfter() : Duration.ofHours(1);
            st.setLastStatus("RATE_LIMITED");
            st.setLastError(trim(rl.getMessage()));
            st.setNextAllowedAt(Instant.now().plus(wait));
            states.save(st);
            log.warn("Sync {} rate-limited: backing off until {}", name, st.getNextAllowedAt());
            return new ProviderReport(name, "RATE_LIMITED", "backing off until " + st.getNextAllowedAt(), 0, 0, 0, 0);
        } catch (Exception e) {
            // one provider failing must never stop the others; retry soon but not in a tight loop
            st.setLastStatus("FAILED");
            st.setLastError(trim(e.toString()));
            st.setNextAllowedAt(Instant.now().plus(Duration.ofMinutes(10)));
            states.save(st);
            log.warn("Sync {} failed: {}", name, e.toString());
            return new ProviderReport(name, "FAILED", trim(e.getMessage()), 0, 0, 0, 0);
        }
    }

    /** Where live-search results are filed. It has the lowest priority, so any synced copy of a job replaces it. */
    private static final JobProvider SEARCH = new JobProvider() {
        public String name() { return "search"; }
        public boolean enabled() { return true; }
        public int priority() { return 0; }
        public Duration minInterval() { return Duration.ZERO; }
        public List<JobMatch> fetch(List<String> queries) { return List.of(); }
    };

    /** Puts what a live search found (LinkedIn, remote job boards) into the store the Dashboard reads. Returns new jobs. */
    public int saveSearchResults(List<JobMatch> found) {
        // company-board results are left to the boards sync, which also knows when they close
        List<JobMatch> real = JobMatch.copies(found.stream()
            .filter(j -> !"career-portal".equals(j.getSource()))
            .filter(j -> j.getApplyUrl() != null && j.getApplyUrl().startsWith("http")).toList());
        if (real.isEmpty()) return 0;
        lock.lock();                       // never write at the same time as a sync
        try {
            return tx.execute(s -> ingest(SEARCH, real, Instant.now()))[0];
        } finally {
            lock.unlock();
        }
    }

    /** Upserts the fetched postings. Returns {inserted, updated, closed}. Runs in one transaction. */
    int[] ingest(JobProvider p, List<JobMatch> fetched, Instant runStart) {
        // one posting per key within the batch (keep the one with the longer description)
        Map<String, JobMatch> batch = new LinkedHashMap<>();
        for (JobMatch j : fetched) {
            if (j == null || blank(j.getTitle()) || blank(j.getCompany())) continue;
            batch.merge(JobNormalizer.dedupeKey(j), j,
                (a, b) -> len(b.getJobDescription()) > len(a.getJobDescription()) ? b : a);
        }
        Map<String, JobEntity> existing = new HashMap<>();
        for (JobEntity e : jobs.findByDedupeKeyIn(batch.keySet())) existing.put(e.getDedupeKey(), e);

        Instant now = Instant.now();
        int inserted = 0, updated = 0;
        List<JobEntity> toSave = new ArrayList<>();
        for (Map.Entry<String, JobMatch> en : batch.entrySet()) {
            JobMatch j = en.getValue();
            JobEntity e = existing.get(en.getKey());
            // a search sighting never touches a job that a synced source owns (it would stop it from closing)
            if (p == SEARCH && e != null && !SEARCH.name().equals(e.getProvider())) continue;
            // a repeat sighting without the description must not erase the one already stored
            if (e != null && blank(j.getJobDescription())) j.setJobDescription(e.getDescription());
            String hash = JobNormalizer.contentHash(j);
            if (e == null) {
                e = new JobEntity();
                e.setDedupeKey(en.getKey());
                e.setFirstSeen(now);
                apply(e, j, p, hash, now);
                inserted++;
            } else {
                e.setLastSeen(now);
                e.setMissedSyncs(0);
                Instant freshPosted = JobNormalizer.parseDate(j.getPostedDate());
                if (freshPosted != null && !freshPosted.equals(e.getPostedAt())) e.setPostedAt(freshPosted);   // corrects older wrong dates
                boolean reopened = e.getStatus() == JobEntity.Status.CLOSED;
                if (reopened) { e.setStatus(JobEntity.Status.ACTIVE); e.setClosedAt(null); }
                if (p.name().equals(e.getProvider())) classify(e, j);        // picks up improved classification rules
                boolean sameOrBetter = p.name().equals(e.getProvider()) || priorityOf(e.getProvider()) <= p.priority();
                boolean takeOver = SEARCH.name().equals(e.getProvider()) && p != SEARCH;
                if (takeOver || (sameOrBetter && !hash.equals(e.getContentHash()))) {
                    apply(e, j, p, hash, now);
                    updated++;
                } else if (reopened) {
                    updated++;
                } else if (blank(e.getDescription()) && !blank(j.getJobDescription())) {
                    e.setDescription(j.getJobDescription());          // a lower-priority provider fills a gap only
                    e.setLastUpdated(now);
                }
            }
            toSave.add(e);
        }
        jobs.saveAll(toSave);

        int closed = 0;
        // A complete-listing provider that returned something: jobs of it that are missing count one miss.
        if (p.fullListing() && !batch.isEmpty()) {
            Set<String> covered = p.coveredCompanies();
            if (covered == null) jobs.incrementMissed(p.name(), runStart, JobEntity.Status.ACTIVE);
            else if (!covered.isEmpty()) jobs.incrementMissedFor(p.name(), runStart, JobEntity.Status.ACTIVE, covered);
            closed = jobs.closeMissed(p.name(), boardMissLimit, now, JobEntity.Status.ACTIVE, JobEntity.Status.CLOSED);
        }
        return new int[]{inserted, updated, closed};
    }

    private void apply(JobEntity e, JobMatch j, JobProvider p, String hash, Instant now) {
        e.setSource(j.getSource() == null ? p.name() : j.getSource());
        e.setProvider(p.name());
        e.setTitle(cut(j.getTitle(), 400));
        e.setCompany(cut(j.getCompany(), 300));
        e.setLocation(cut(j.getLocation(), 400));
        e.setApplyUrl(cut(j.getApplyUrl(), 2000));
        e.setDescription(j.getJobDescription());
        e.setSalaryRange(cut(j.getSalaryRange(), 200));
        e.setCompanyType(CompanyClassifier.classify(j.getCompany(), e.getSource()));
        classify(e, j);
        Instant posted = JobNormalizer.parseDate(j.getPostedDate());
        if (posted != null) e.setPostedAt(posted);
        e.setContentHash(hash);
        e.setStatus(JobEntity.Status.ACTIVE);
        e.setClosedAt(null);
        e.setMissedSyncs(0);
        e.setLastSeen(now);
        e.setLastUpdated(now);
    }

    private static void classify(JobEntity e, JobMatch j) {
        e.setWorkMode(JobNormalizer.workMode(j.getWorkMode(), j.getTitle(), j.getLocation(), j.getJobDescription()));
        e.setEmploymentType(JobNormalizer.employmentType(j.getEmploymentType(), j.getTitle(), j.getJobDescription()));
        e.setMinYears(j.getMinYears() != null ? j.getMinYears() : JobNormalizer.minYears(j.getTitle(), j.getJobDescription()));
    }

    private int priorityOf(String providerName) {
        for (JobProvider q : providers) if (q.name().equals(providerName)) return q.priority();
        return -1;
    }

    // ── queries for keyword-based providers ──────────────────────────────────

    /** Search keywords from the most recently used resumes; configured defaults when none exists. */
    List<String> buildQueries() {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        try {
            List<ResumeEntity> recent = resumes.recent();
            for (ResumeEntity r : recent.subList(0, Math.min(2, recent.size())))
                out.addAll(queryBuilder.buildQueries(resumes.toProfile(r)));
        } catch (Exception e) {
            log.warn("Could not derive queries from stored resumes: {}", e.toString());
        }
        if (out.isEmpty())
            for (String q : defaultQueries.split(",")) if (!q.isBlank()) out.add(q.trim());
        return new ArrayList<>(out);
    }

    // ── status for the dashboard ─────────────────────────────────────────────

    public record ProviderStatus(String provider, boolean configured, String lastStatus, String lastError,
                                 Instant lastRunAt, Instant lastSuccessAt, Instant nextAllowedAt,
                                 int lastFetched, int lastInserted, int lastUpdated, int lastClosed) {}

    public record Status(Instant lastSyncAt, boolean running, boolean enabled, long activeJobs, long closedJobs,
                         List<ProviderStatus> providers) {}

    public Status status() {
        Map<String, SyncStateEntity> byName = new HashMap<>();
        for (SyncStateEntity s : states.findAll()) byName.put(s.getProvider(), s);
        Instant last = null;
        List<ProviderStatus> list = new ArrayList<>();
        for (JobProvider p : providers) {
            SyncStateEntity s = byName.get(p.name());
            if (s != null && s.getLastSuccessAt() != null && (last == null || s.getLastSuccessAt().isAfter(last)))
                last = s.getLastSuccessAt();
            list.add(new ProviderStatus(p.name(), p.enabled(),
                s == null ? null : s.getLastStatus(), s == null ? null : s.getLastError(),
                s == null ? null : s.getLastRunAt(), s == null ? null : s.getLastSuccessAt(),
                s == null ? null : s.getNextAllowedAt(),
                s == null ? 0 : s.getLastFetched(), s == null ? 0 : s.getLastInserted(),
                s == null ? 0 : s.getLastUpdated(), s == null ? 0 : s.getLastClosed()));
        }
        return new Status(last, lock.isLocked(), enabled,
            jobs.countByStatus(JobEntity.Status.ACTIVE), jobs.countByStatus(JobEntity.Status.CLOSED), list);
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static int len(String s) { return s == null ? 0 : s.length(); }
    private static String cut(String s, int n) { return s == null ? null : (s.length() > n ? s.substring(0, n) : s); }
    private static String trim(String s) { return s == null ? null : cut(s, 480); }
}
