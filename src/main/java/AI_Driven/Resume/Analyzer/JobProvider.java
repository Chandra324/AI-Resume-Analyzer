package AI_Driven.Resume.Analyzer;

import java.time.Duration;
import java.util.List;

/**
 * A source of job openings for the background synchronisation. Implementations must only use the provider's
 * official/public API with credentials taken from the environment, and must signal HTTP 429 with
 * {@link RateLimitedException} so the scheduler backs off.
 */
public interface JobProvider {

    /** Short stable id: boards, adzuna, jsearch, jooble. */
    String name();

    /** False when credentials/configuration are missing: the provider is then skipped, not failed. */
    boolean enabled();

    /** Which record wins when two providers list the same job (higher = more direct company link). */
    int priority();

    /** Minimum time between two calls (protects free-tier quotas). */
    Duration minInterval();

    /** True when a call returns a quota-limited paid/free-tier API (manual "force" does not bypass the interval). */
    default boolean quotaLimited() { return true; }

    /** True when one call returns EVERY open job of the sources it covers, so a job missing from it is closed. */
    default boolean fullListing() { return false; }

    /** For full-listing providers: the sources that answered this run (null = all). Jobs of failed sources are not marked missing. */
    default java.util.Set<String> coveredCompanies() { return null; }

    /** Fetch openings. {@code queries} are search keywords derived from the stored resumes. */
    List<JobMatch> fetch(List<String> queries) throws Exception;

    /** Thrown on HTTP 429 / quota exhaustion. */
    class RateLimitedException extends RuntimeException {
        private final Duration retryAfter;
        public RateLimitedException(String message, Duration retryAfter) {
            super(message);
            this.retryAfter = retryAfter;
        }
        public Duration retryAfter() { return retryAfter; }
    }
}
