package AI_Driven.Resume.Analyzer;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * Company career boards (Greenhouse, Lever, Ashby, SmartRecruiters, Workable, Recruitee): anonymous public APIs
 * that list every open job, so a job that disappears from them is really closed. Direct company apply links.
 */
@Component
public class BoardsJobProvider implements JobProvider {

    private final CompanyBoardService boards;

    @Value("${sync.boards.min-interval-minutes:60}")
    private long minIntervalMinutes;

    public BoardsJobProvider(CompanyBoardService boards) { this.boards = boards; }

    @Override public String name() { return "boards"; }
    @Override public boolean enabled() { return true; }
    @Override public int priority() { return 3; }
    @Override public Duration minInterval() { return Duration.ofMinutes(minIntervalMinutes); }
    @Override public boolean quotaLimited() { return false; }
    @Override public boolean fullListing() { return true; }

    @Override public java.util.Set<String> coveredCompanies() { return boards.coveredCompanies(); }

    @Override
    public List<JobMatch> fetch(List<String> queries) {
        return boards.fetchIndiaTechJobs();
    }
}
