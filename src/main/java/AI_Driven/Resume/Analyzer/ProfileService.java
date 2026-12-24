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
    private final ObjectMapper mapper = new ObjectMapper()
        .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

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

        // Speed: the known-technology vocabulary is matched by regex (instant, exact). The model only has to find
        // technologies that list does not cover, which keeps its output (the slow part on a CPU) short.
        List<String> detected = verifiedSkills(List.of(), resumeText);
        String prompt = "You are a senior technical recruiter. Read this resume and answer with JSON only.\n\n"
            + "Already detected technologies (do NOT repeat these): "
            + (detected.isEmpty() ? "none" : String.join(", ", detected)) + "\n\n"
            + "Fields:\n"
            + "fullName (string),\n"
            + "currentRole (string: the job title as written in the resume),\n"
            + "yearsOfExperience (integer: total professional experience; use the number stated in the resume, "
            + "otherwise count from the work-history dates; 0 if unknown),\n"
            + "skills (array: ONLY additional technologies, tools, frameworks, databases, cloud services or methods "
            + "that appear in the resume and are NOT in the detected list; max 25; [] if none),\n"
            + "targetRoles (array of 2-3 job titles close to the candidate's current role: same seniority and same "
            + "main technology stack, not a different specialty),\n"
            + "location (string),\n"
            + "projects (array: names of projects actually listed in the resume, [] if none),\n"
            + "summary (string: ONE sentence, max 30 words, professional tone)\n\n"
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
            // Keep ONLY skills that literally appear in the resume (small models hallucinate),
            // then add anything from the known-tech vocabulary that the model missed.
            profile.setSkills(inResumeOrder(verifiedSkills(profile.getSkills(), resumeText), resumeText));
            profile.setCurrentRole(verifiedRole(profile.getCurrentRole(), resumeText));
            profile.setProjects(verifiedProjects(profile.getProjects(), resumeText));

            List<String> roles = profile.getTargetRoles() != null
                ? new ArrayList<>(profile.getTargetRoles())
                : new ArrayList<>();
            if (roles.isEmpty() && profile.getCurrentRole() != null && !profile.getCurrentRole().isBlank())
                roles.add(profile.getCurrentRole());
            if (roles.isEmpty()) roles.add(targetRole);
            profile.setTargetRoles(roles);

            // Small local models often get years wrong: trust an explicit "N years" in the resume,
            // reject absurd values, then derive the level from the years.
            int explicitYears = explicitYears(resumeText);
            int years = profile.getYearsOfExperience();
            if (explicitYears >= 0 && explicitYears <= 40) years = explicitYears;
            else if (years < 0 || years > 40) years = 0;
            // Best evidence: add up the work-history date ranges (a stated "4+ years" is only a rounded claim).
            int months = experienceMonths(resumeText);
            profile.setExperienceMonths(months);
            if (months > 0) years = Math.max(1, (int) Math.round(months / 12.0));   // a short internship is not "unknown"
            if (years <= 0) years = yearsExperience;
            profile.setYearsOfExperience(years);
            profile.setExperienceLevel(years <= 1 ? "fresher" : years <= 3 ? "junior" : years <= 6 ? "mid" : "senior");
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
            fallback.setSkills(verifiedSkills(List.of(), resumeText));
            fallback.setTargetRoles(new ArrayList<>(List.of(targetRole)));
            fallback.setSummary("");
            return fallback;
        }
    }

    static final List<String> VOCAB = List.of(
        "Java", "Core Java", "Spring", "Spring Boot", "Spring MVC", "Spring Security", "Hibernate", "JPA", "Maven", "Gradle",
        "JavaScript", "TypeScript", "React", "React.js", "Angular", "Vue.js", "Node.js", "Express.js", "Next.js", "Redux",
        "HTML", "CSS", "Bootstrap", "Tailwind CSS", "jQuery", "Python", "Django", "Flask", "FastAPI", "C", "C++", "C#", ".NET",
        "Go", "Kotlin", "PHP", "Ruby", "Rust", "SQL", "MySQL", "PostgreSQL", "Oracle", "MongoDB", "Redis", "SQLite",
        "REST APIs", "GraphQL", "Microservices", "Kafka", "RabbitMQ", "Docker", "Kubernetes", "Jenkins", "Git", "GitHub",
        "GitLab", "CI/CD", "AWS", "Azure", "GCP", "Linux", "Postman", "Swagger", "JUnit", "Mockito", "Selenium", "Jira",
        "Agile", "Scrum", "Data Structures", "Algorithms", "OOP", "Multithreading", "Machine Learning", "Pandas", "NumPy",
        "Android", "Flutter", "Terraform", "Ansible", "Nginx", "Thymeleaf", "JSP", "Servlets", "JDBC", "Lombok", "Spring AI",
        "AKS", "Azure DevOps", "Application Gateway", "Azure Event Hub", "Kong Konnect", "GitHub Actions", "GitHub Copilot",
        "LangChain4j", "Ollama", "RAG", "PGVector", "OpenAPI", "SOAP APIs", "PL/SQL", "Tomcat", "Apache JMeter", "WordPress",
        // Exact-match entries: found instantly and identically on every run, so the (slow, less reliable) LLM is not needed for them.
        "Spring Data JPA", "Spring Cloud", "Spring Batch", "Spring WebFlux", "HTML5", "CSS3", "OAuth", "JWT",
        "LLMs", "GenAI", "Prompt Engineering", "Embeddings", "Vector Databases", "Semantic Search", "Agentic AI",
        "OpenAI", "Hugging Face", "TensorFlow", "PyTorch", "Apache Spark", "Hadoop", "Airflow",
        "Elasticsearch", "gRPC", "Cassandra", "DynamoDB", "Quarkus", "Liquibase", "Flyway", "Testcontainers",
        "SonarQube", "Helm", "ArgoCD", "Prometheus", "Grafana", "Splunk", "Cypress", "Playwright", "Jest", "Webpack", "NestJS");

    private static final java.util.concurrent.ConcurrentHashMap<String, java.util.regex.Pattern> PATTERN_CACHE =
        new java.util.concurrent.ConcurrentHashMap<>();

    private static final String MON = "(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\.?";
    private static final java.util.regex.Pattern DATE_RANGE = java.util.regex.Pattern.compile(
        "\\b" + MON + "\\s*,?\\s*(20\\d\\d|19\\d\\d)\\s*(?:-|–|—|to)\\s*(?:" + MON + "\\s*,?\\s*(20\\d\\d|19\\d\\d)|(present|current|till date|now|ongoing))",
        java.util.regex.Pattern.CASE_INSENSITIVE);

    private static final java.util.regex.Pattern NON_WORK_HEADING = java.util.regex.Pattern.compile(
        "(?i)^\\W*(education|educational|academics?|projects?|personal projects|certifications?|courses)\\b[^\\d]{0,30}$");
    private static final java.util.regex.Pattern WORK_HEADING = java.util.regex.Pattern.compile(
        "(?i)^\\W*((work|professional|relevant) )?(experience|employment|work history|career|internships?|professional background)\\b[^\\d]{0,30}$");
    private static final java.util.regex.Pattern DEGREE = java.util.regex.Pattern.compile(
        "(?i)\\b(b\\.?tech|m\\.?tech|b\\.e\\.|bachelor|master of|bca|mca|b\\.?sc|m\\.?sc|diploma|intermediate|cgpa)(?![a-z])");

    /** The resume without education / project / certification lines, whose date ranges are not work experience. */
    private static String workHistory(String text) {
        StringBuilder out = new StringBuilder();
        boolean skipping = false, previousWasDegree = false;
        for (String line : text.split("\\R")) {
            String l = line.trim();
            if (WORK_HEADING.matcher(l).find()) skipping = false;
            else if (NON_WORK_HEADING.matcher(l).find()) skipping = true;
            boolean degree = DEGREE.matcher(l).find();
            // "B.Tech, XYZ College" with its dates alone on the next line
            boolean datesOfDegree = previousWasDegree && DATE_RANGE.matcher(l).replaceAll("").replaceAll("\\W", "").isEmpty();
            if (!skipping && !degree && !datesOfDegree) out.append(line).append('\n');
            previousWasDegree = degree;
        }
        return out.toString();
    }

    private static int monthIndex(String mon, String year) {
        int m = "janfebmaraprmayjunjulaugsepoctnovdec".indexOf(mon.substring(0, 3).toLowerCase()) / 3;
        return Integer.parseInt(year) * 12 + m;
    }

    /**
     * Total months of work experience, counted from the "Mon YYYY - Mon YYYY / Present" ranges in the resume.
     * Overlapping ranges are merged so two jobs held at the same time are not counted twice; both end months
     * are inclusive. Returns 0 when the resume has no such date ranges.
     */
    static int experienceMonths(String text) {
        if (text == null) return 0;
        java.time.LocalDate today = java.time.LocalDate.now();
        int nowIdx = today.getYear() * 12 + today.getMonthValue() - 1;
        java.util.List<int[]> ranges = new ArrayList<>();
        java.util.regex.Matcher m = DATE_RANGE.matcher(workHistory(text));
        while (m.find()) {
            int start = monthIndex(m.group(1), m.group(2));
            int end = m.group(5) != null ? nowIdx : monthIndex(m.group(3), m.group(4));
            end = Math.min(end, nowIdx);
            if (end >= start && end - start <= 12 * 45) ranges.add(new int[]{start, end});
        }
        ranges.sort(java.util.Comparator.comparingInt(r -> r[0]));
        int total = 0, curStart = -1, curEnd = -1;
        for (int[] r : ranges) {
            if (curEnd < 0 || r[0] > curEnd + 1) {
                if (curEnd >= 0) total += curEnd - curStart + 1;
                curStart = r[0]; curEnd = r[1];
            } else curEnd = Math.max(curEnd, r[1]);
        }
        if (curEnd >= 0) total += curEnd - curStart + 1;
        return total;
    }

    private static final java.util.regex.Pattern YEARS = java.util.regex.Pattern
        .compile("(\\d{1,2})(?:\\.\\d)?\\s*\\+?\\s*(?:years|yrs)", java.util.regex.Pattern.CASE_INSENSITIVE);

    /**
     * Years of experience stated in the resume, or -1. A figure next to the word "experience" ("4+ years of
     * professional experience") wins over a stray "2 years" elsewhere ("2 years of Kafka"); the largest such
     * figure is the overall total. Without any such sentence, the first "N years" is used.
     */
    static int explicitYears(String text) {
        if (text == null) return -1;
        java.util.regex.Matcher m = YEARS.matcher(text);
        int first = -1, best = -1;
        while (m.find()) {
            int n = Integer.parseInt(m.group(1));
            if (first < 0) first = n;
            int from = Math.max(0, m.start() - 50), to = Math.min(text.length(), m.end() + 50);
            if (text.substring(from, to).toLowerCase().contains("experience") && n <= 40) best = Math.max(best, n);
        }
        return best >= 0 ? best : first;
    }

    /** Skills ordered by where the resume first mentions them (stable, and puts what the candidate leads with first). */
    static List<String> inResumeOrder(List<String> skills, String resumeText) {
        List<String> out = new ArrayList<>(skills);
        java.util.Map<String, Integer> pos = new java.util.HashMap<>();
        for (String s : out) {
            java.util.regex.Matcher m = skillPattern(s).matcher(resumeText);
            pos.put(s, m.find() ? m.start() : Integer.MAX_VALUE);
        }
        out.sort(java.util.Comparator.comparingInt(pos::get));
        return out;
    }

    /** Matches the skill as a whole token; tolerant to "Node.js" / "NodeJS" / "Spring Boot" / "SpringBoot". */
    static java.util.regex.Pattern skillPattern(String skill) {
        return PATTERN_CACHE.computeIfAbsent(skill, ProfileService::compileSkillPattern);
    }

    private static java.util.regex.Pattern compileSkillPattern(String skill) {
        StringBuilder sb = new StringBuilder();
        boolean sep = false;
        for (char ch : skill.trim().toCharArray()) {
            if (Character.isLetterOrDigit(ch) || ch == '+' || ch == '#') {
                sb.append(java.util.regex.Pattern.quote(String.valueOf(ch)));
                sep = false;
            } else if (!sep) {
                sb.append("[\\s.\\-_/]*");
                sep = true;
            }
        }
        return java.util.regex.Pattern.compile("(?<![\\p{L}\\p{N}+#])" + sb + "(?![\\p{L}\\p{N}+#])",
            java.util.regex.Pattern.CASE_INSENSITIVE);
    }

    // "Go" and "C" are also ordinary words ("go to market", "Section C"): in a resume they must look like a list entry
    private static final String ITEM_START = "(?<=(?:^|[,:|/•(])[ \\t]{0,3})";
    private static final String ITEM_END = "(?=[ \\t]*(?:[,|/);•]|\\.?$)| (?:and|programming|language)\\b)";
    private static final java.util.regex.Pattern GO = java.util.regex.Pattern.compile(
        "\\b(?i:golang)\\b|" + ITEM_START + "Go" + ITEM_END, java.util.regex.Pattern.MULTILINE);
    private static final java.util.regex.Pattern C_LANG = java.util.regex.Pattern.compile(
        ITEM_START + "C" + ITEM_END, java.util.regex.Pattern.MULTILINE);

    private static java.util.regex.Pattern resumePattern(String skill) {
        String s = skill.trim();
        if (s.equalsIgnoreCase("go")) return GO;
        if (s.equalsIgnoreCase("c")) return C_LANG;
        return skillPattern(skill);
    }

    private static boolean inResume(String skill, String resumeText) {
        return skill != null && !skill.isBlank() && resumePattern(skill).matcher(resumeText).find();
    }

    private static String key(String s) {
        return s.toLowerCase().replaceAll("[^a-z0-9+#]", "");
    }

    static List<String> verifiedSkills(List<String> fromModel, String resumeText) {
        java.util.LinkedHashMap<String, String> out = new java.util.LinkedHashMap<>();
        if (fromModel != null)
            for (String s : fromModel)
                if (inResume(s, resumeText)) out.putIfAbsent(key(s), s.trim());
        // vocabulary hits use the canonical spelling (e.g. "Kong Konnect", not "KongKonnect")
        for (String s : VOCAB)
            if (inResume(s, resumeText)) out.put(key(s), s);

        // Drop a skill whose every occurrence sits inside a longer skill ("Spring" in "Spring Boot",
        // "React" in "React.js", "GitHub" in "GitHub Actions").
        java.util.Map<String, List<int[]>> spans = new java.util.LinkedHashMap<>();
        for (String k : out.keySet()) {
            List<int[]> list = new ArrayList<>();
            java.util.regex.Matcher m = resumePattern(out.get(k)).matcher(resumeText);
            while (m.find()) list.add(new int[]{m.start(), m.end()});
            spans.put(k, list);
        }
        List<String> result = new ArrayList<>();
        for (String k : out.keySet()) {
            boolean standalone = false;
            for (int[] a : spans.get(k)) {
                // "GitHub: github.com/x" (link label) and "spring-projects/spring-ai" (repo path) are not skill mentions
                char next = a[1] < resumeText.length() ? resumeText.charAt(a[1]) : ' ';
                char after = a[1] + 1 < resumeText.length() ? resumeText.charAt(a[1] + 1) : ' ';
                boolean notAMention = next == ':' || ((next == '-' || next == '/' || next == '.') && Character.isLetter(after));
                boolean covered = notAMention;
                for (String other : out.keySet()) {
                    if (other.equals(k)) continue;
                    for (int[] b : spans.get(other)) {
                        boolean inside = b[0] <= a[0] && a[1] <= b[1] && (b[1] - b[0]) > (a[1] - a[0]);
                        if (inside) { covered = true; break; }
                    }
                    if (covered) break;
                }
                if (!covered) { standalone = true; break; }
            }
            if (standalone) result.add(out.get(k));
        }
        return result;
    }

    /**
     * Project names from the model are kept only if their words really appear in the resume
     * (at least 60% of the words longer than 2 characters), so a small model cannot invent projects.
     */
    static List<String> verifiedProjects(List<String> fromModel, String resumeText) {
        List<String> out = new ArrayList<>();
        if (fromModel == null || resumeText == null) return out;
        String hay = resumeText.toLowerCase();
        for (String p : fromModel) {
            if (p == null || p.isBlank() || out.size() >= 8) continue;
            String name = p.trim();
            int total = 0, found = 0;
            for (String w : name.toLowerCase().split("[^a-z0-9+#.]+")) {
                if (w.length() <= 2) continue;
                total++;
                if (hay.contains(w)) found++;
            }
            if (total > 0 && found * 10 >= total * 6 && !out.contains(name)) out.add(name);
        }
        return out;
    }

    /** Current role must be wording that is really in the resume; otherwise use the resume headline. */
    static String verifiedRole(String modelRole, String resumeText) {
        if (modelRole != null && !modelRole.isBlank()
            && java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(modelRole.trim()),
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(resumeText).find())
            return modelRole.trim();
        String[] lines = resumeText.split("\\R");
        int seen = 0;
        for (String line : lines) {
            if (line.isBlank()) continue;
            if (++seen == 2) {
                String headline = line.split("\\|")[0].trim();
                if (headline.matches("(?i).*(engineer|developer|analyst|architect|consultant|lead|manager).*"))
                    return headline;
                break;
            }
        }
        return modelRole == null ? "" : modelRole.trim();
    }
}