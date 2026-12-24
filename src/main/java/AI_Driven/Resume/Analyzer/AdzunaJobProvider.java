package AI_Driven.Resume.Analyzer;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Adzuna API (aggregates many boards). Needs ADZUNA_APP_ID / ADZUNA_APP_KEY. Reuses the existing client. */
@Component
public class AdzunaJobProvider implements JobProvider {

    private final JobSearchService search;

    @Value("${adzuna.app-id:}") private String appId;
    @Value("${adzuna.app-key:}") private String appKey;
    @Value("${sync.adzuna.min-interval-minutes:240}") private long minIntervalMinutes;

    public AdzunaJobProvider(JobSearchService search) { this.search = search; }

    @Override public String name() { return "adzuna"; }
    @Override public boolean enabled() { return !appId.isBlank() && !appKey.isBlank(); }
    @Override public int priority() { return 1; }
    @Override public Duration minInterval() { return Duration.ofMinutes(minIntervalMinutes); }

    @Override
    public List<JobMatch> fetch(List<String> queries) {
        List<JobMatch> out = new ArrayList<>();
        for (String q : queries) out.addAll(search.searchAdzuna(q, "in", "India"));
        return out;
    }
}
