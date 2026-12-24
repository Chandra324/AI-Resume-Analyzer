package AI_Driven.Resume.Analyzer;

import lombok.Data;
import java.util.List;

/**
 * Stores what the AI extracted from the user's resume.
 * This is built ONCE when resume is uploaded and reused for all job searches.
 */
@Data
public class UserProfile {
    private String fullName;
    private String currentRole;
    private String experienceLevel;   // fresher / junior / mid / senior
    private int yearsOfExperience;
    private int experienceMonths;    // total months worked, summed from the resume's work-history dates (0 = no dates found)
    private List<String> skills;
    private List<String> targetRoles;
    private List<String> userSkills;  // typed in by the user; also listed in skills
    private String location;
    private String resumeText;        // original extracted text
    private String summary;           // AI-generated 2-line summary
    private List<String> projects;    // project names found in the resume (verified against the text)
}