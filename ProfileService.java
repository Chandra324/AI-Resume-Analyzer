package AI_Driven.Resume.Analyzer;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class ProfileService {

    private final ChatClient chatClient;
    private final ObjectMapper mapper = new ObjectMapper();

    @Value("${app.user.target-role:Full Stack Developer}")
    private String targetRole;

    @Value("${app.user.experience-level:junior}")
    private String experienceLevel;

    @Value("${app.user.years-experience:2}")
    private int yearsExperience;

    @Value("${app.user.location:Bengaluru}")
    private String defaultLocation;

    public ProfileService(ChatClient.Builder builder) {
        this.chatClient = builder.build();
    }

    public UserProfile buildProfile(String resumeText) {

        // Deep skill extraction prompt — scans everywhere in the resume
        String prompt = "You are a senior technical recruiter. Extract ALL information from this resume.\n\n"
            + "CRITICAL INSTRUCTIONS FOR SKILLS:\n"
            + "1. Scan EVERY line — skills section, project descriptions, work experience bullets, certifications\n"
            + "2. Extract EVERY technology, tool, language, framework, database, cloud service, methodology\n"
            + "3. Expand abbreviations: JS=JavaScript, SB=Spring Boot, RJ=React.js, etc.\n"
            + "4. Include soft mentions inside sentences e.g. 'built using React and Node.js' → add React, Node.js\n"
            + "5. Do NOT miss skills hidden in project bullets or experience descriptions\n"
            + "6. Include both the abbreviation AND full form if both appear\n\n"
            + "FOR YEARS OF EXPERIENCE:\n"
            + "- Read the ACTUAL dates from work experience sections\n"
            + "- Calculate total months/years from all positions\n"
            + "- Do NOT guess — use only what is written in the resume\n\n"
            + "Respond ONLY with valid JSON, no markdown, no explanation:\n"
            + "fullName (string),\n"
            + "currentRole (string),\n"
            + "experienceLevel (string: fresher/junior/mid/senior),\n"
            + "yearsOfExperience (integer),\n"
            + "skills (array of strings — include EVERYTHING technical found anywhere in the resume),\n"
            + "targetRoles (array of 2-3 roles that match this person's background),\n"
            + "location (string),\n"
            + "summary (string: 2 sentences describing the candidate professionally)\n\n"
            + "RESUME TEXT:\n" + resumeText;

        String response = chatClient.prompt()
            .user(prompt)
            .call()
            .content();

        try {
            String json = response.replaceAll("(?s)```json|```", "").trim();
            // Handle case where AI adds text before/after the JSON object
            int start = json.indexOf('{');
            int end   = json.lastIndexOf('}');
            if (start >= 0 && end > start) {
                json = json.substring(start, end + 1);
            }

            UserProfile profile = mapper.readValue(json, UserProfile.class);
            profile.setResumeText(resumeText);

            // Always use mutable ArrayList — List.of() is immutable and causes crashes
            profile.setSkills(profile.getSkills() != null
                ? new ArrayList<>(profile.getSkills())
                : new ArrayList<>());

            List<String> roles = profile.getTargetRoles() != null
                ? new ArrayList<>(profile.getTargetRoles())
                : new ArrayList<>();
            if (!roles.contains(targetRole)) roles.add(0, targetRole);
            profile.setTargetRoles(roles);

            if (profile.getExperienceLevel() == null || profile.getExperienceLevel().isBlank())
                profile.setExperienceLevel(experienceLevel);
            if (profile.getYearsOfExperience() <= 0)
                profile.setYearsOfExperience(yearsExperience);
            if (profile.getLocation() == null || profile.getLocation().isBlank())
                profile.setLocation(defaultLocation);

            System.out.println("[ProfileService] Extracted " + profile.getSkills().size()
                + " skills for: " + profile.getFullName());
            return profile;

        } catch (Exception e) {
            System.err.println("[ProfileService] Parse error: " + e.getMessage() + " — using fallback");
            UserProfile fallback = new UserProfile();
            fallback.setResumeText(resumeText);
            fallback.setCurrentRole(targetRole);
            fallback.setExperienceLevel(experienceLevel);
            fallback.setYearsOfExperience(yearsExperience);
            fallback.setLocation(defaultLocation);
            fallback.setSkills(new ArrayList<>(List.of(
                "Java", "Core Java", "React", "Spring Boot", "JavaScript",
                "MySQL", "Git", "Spring MVC", "REST APIs", "HTML", "CSS")));
            fallback.setTargetRoles(new ArrayList<>(List.of(targetRole, "Software Engineer")));
            fallback.setSummary("Junior Full Stack Developer seeking new opportunities.");
            return fallback;
        }
    }
}