package AI_Driven.Resume.Analyzer;

import lombok.Data;
import java.util.List;

/**
 * Represents one job posting with its AI match analysis.
 */
@Data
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
}