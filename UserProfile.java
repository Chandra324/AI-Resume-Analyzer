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
    private List<String> skills;
    private List<String> targetRoles;
    private String location;
    private String resumeText;        // original extracted text
    private String summary;           // AI-generated 2-line summary
}