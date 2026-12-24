package AI_Driven.Resume.Analyzer;

import lombok.Data;
import java.util.List;

/**
 * Represents one job posting with its AI match analysis.
 */
@Data
@lombok.Builder(toBuilder = true)
@lombok.NoArgsConstructor
@lombok.AllArgsConstructor
public class JobMatch {
    private String title;
    private String company;
    private String location;
    private String applyUrl;
    private String source;            // "naukri" or "linkedin"
    private int matchScore;           // 0–100
    private List<String> matchedSkills;
    private List<String> missingSkills;
    private String coverLetter;       // AI-generated, tailored per job
    private String jobDescription;    // scraped text
    private String postedDate;
    private String salaryRange;
    private String companyType;       // GCC / MNC / Services / Product / Startup / Staffing / Hiring post / Other

    // ── added for the stored-jobs dashboard (all optional, ignored by the older endpoints) ──
    private Long id;                          // database id of the stored job
    private String workMode;                  // REMOTE / HYBRID / ONSITE / UNKNOWN
    private String employmentType;            // FULL_TIME / CONTRACT / PART_TIME / INTERNSHIP / null when unknown
    private Integer minYears;                 // minimum years the posting asks for, null when it does not say
    private String reason;                    // plain-language explanation of the score
    private List<String> missingRequiredSkills; // skills the posting requires that the resume does not show
    private Integer semanticScore;            // 0-100 embedding similarity, null when not computed
    private String status;                    // ACTIVE / CLOSED
    private String firstSeen;                 // ISO instant the job entered the store

    /** Independent copies: cached postings are scored and tagged per request, which must not touch the cache. */
    static List<JobMatch> copies(List<JobMatch> in) {
        return in.stream().map(j -> j.toBuilder().build()).collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
    }
}
