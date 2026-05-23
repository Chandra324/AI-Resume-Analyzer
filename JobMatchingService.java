package AI_Driven.Resume.Analyzer;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Uses fuzzy + alias-aware skill matching to score jobs 0-100.
 * Fixes: exact-match was missing "Spring Boot" when JD says "springboot" etc.
 */
@Service
public class JobMatchingService {

    private final ChatClient chatClient;

    // ── Alias map: candidate skill → all JD variants that should match ──────
    private static final Map<String, List<String>> SKILL_ALIASES = new LinkedHashMap<>();
    static {
        SKILL_ALIASES.put("java",               List.of("java", "core java", "java developer", "java programming", "java 8", "java 11", "java 17", "java 21", "jdk"));
        SKILL_ALIASES.put("core java",          List.of("core java", "java", "java se", "java standard edition"));
        SKILL_ALIASES.put("spring boot",        List.of("spring boot", "springboot", "spring-boot", "spring boot framework", "spring framework", "spring"));
        SKILL_ALIASES.put("spring",             List.of("spring", "spring framework", "spring boot", "springboot", "spring mvc", "spring core"));
        SKILL_ALIASES.put("spring mvc",         List.of("spring mvc", "springmvc", "spring web mvc", "spring framework", "spring boot"));
        SKILL_ALIASES.put("spring security",    List.of("spring security", "springsecurity", "spring-security", "oauth", "jwt", "authentication", "authorization"));
        SKILL_ALIASES.put("spring data jpa",    List.of("spring data jpa", "spring data", "jpa", "hibernate", "orm", "spring jpa"));
        SKILL_ALIASES.put("hibernate",          List.of("hibernate", "jpa", "spring data jpa", "orm", "object relational mapping"));
        SKILL_ALIASES.put("jpa",                List.of("jpa", "hibernate", "spring data jpa", "orm"));
        SKILL_ALIASES.put("rest apis",          List.of("rest api", "rest apis", "restful", "restful api", "rest", "rest services", "api development", "web services", "rest web services", "http api", "openapi", "swagger"));
        SKILL_ALIASES.put("rest api design",    List.of("rest api design", "restful design", "api design", "openapi", "swagger", "rest api", "restful api"));
        SKILL_ALIASES.put("openapi",            List.of("openapi", "swagger", "open api", "api documentation", "rest api"));
        SKILL_ALIASES.put("microservices",      List.of("microservices", "micro services", "microservice", "micro-services", "distributed systems", "service oriented"));
        SKILL_ALIASES.put("kafka",              List.of("kafka", "apache kafka", "kafka streams", "event streaming", "message queue", "event hub", "event driven", "messaging"));
        SKILL_ALIASES.put("docker",             List.of("docker", "containerization", "containers", "dockerfile", "docker compose", "container"));
        SKILL_ALIASES.put("kubernetes",         List.of("kubernetes", "k8s", "aks", "eks", "gke", "container orchestration", "azure kubernetes", "kubectl"));
        SKILL_ALIASES.put("azure",              List.of("azure", "microsoft azure", "azure cloud", "azure devops", "azure services", "aks", "azure event hub", "azure application gateway", "cloud"));
        SKILL_ALIASES.put("aws",                List.of("aws", "amazon web services", "amazon aws", "ec2", "s3", "lambda", "cloud", "amazon cloud"));
        SKILL_ALIASES.put("mysql",              List.of("mysql", "my sql", "sql", "relational database", "rdbms", "database", "mariadb"));
        SKILL_ALIASES.put("sql",                List.of("sql", "mysql", "postgresql", "oracle", "mssql", "database query", "rdbms"));
        SKILL_ALIASES.put("git",                List.of("git", "github", "gitlab", "bitbucket", "version control", "source control", "scm"));
        SKILL_ALIASES.put("ci/cd",              List.of("ci/cd", "cicd", "ci cd", "continuous integration", "continuous deployment", "continuous delivery", "github actions", "jenkins", "azure devops", "devops"));
        SKILL_ALIASES.put("jenkins",            List.of("jenkins", "ci/cd", "pipeline", "continuous integration", "github actions"));
        SKILL_ALIASES.put("multithreading",     List.of("multithreading", "multi threading", "multi-threading", "concurrent", "concurrency", "thread", "java concurrency", "executor"));
        SKILL_ALIASES.put("jdbc",               List.of("jdbc", "java database connectivity", "database connectivity", "sql", "database"));
        SKILL_ALIASES.put("servlets",           List.of("servlets", "servlet", "java servlet", "jsp", "java web"));
        SKILL_ALIASES.put("jsp",                List.of("jsp", "java server pages", "servlets", "java web"));
        SKILL_ALIASES.put("tomcat",             List.of("tomcat", "apache tomcat", "servlet container", "application server", "web server"));
        SKILL_ALIASES.put("maven",              List.of("maven", "apache maven", "build tool", "gradle", "build"));
        SKILL_ALIASES.put("gradle",             List.of("gradle", "build tool", "maven", "build"));
        SKILL_ALIASES.put("react js",           List.of("react", "reactjs", "react js", "react.js", "frontend", "front end", "ui development"));
        SKILL_ALIASES.put("javascript",         List.of("javascript", "js", "es6", "ecmascript", "typescript", "frontend"));
        SKILL_ALIASES.put("typescript",         List.of("typescript", "ts", "javascript", "js"));
        SKILL_ALIASES.put("html5",              List.of("html", "html5", "html 5", "frontend", "web development"));
        SKILL_ALIASES.put("css3",               List.of("css", "css3", "css 3", "styling", "frontend"));
        SKILL_ALIASES.put("html",               List.of("html", "html5", "frontend", "web"));
        SKILL_ALIASES.put("css",                List.of("css", "css3", "sass", "scss", "styling"));
        SKILL_ALIASES.put("bootstrap",          List.of("bootstrap", "ui framework", "css framework", "responsive design"));
        SKILL_ALIASES.put("jira",               List.of("jira", "atlassian", "project management", "agile", "scrum", "issue tracking"));
        SKILL_ALIASES.put("sdlc",               List.of("sdlc", "software development lifecycle", "software development life cycle", "agile", "scrum", "waterfall"));
        SKILL_ALIASES.put("agile",              List.of("agile", "scrum", "kanban", "sprint", "sdlc", "jira"));
        SKILL_ALIASES.put("junit",              List.of("junit", "junit5", "unit testing", "testing", "tdd", "mockito", "test"));
        SKILL_ALIASES.put("mockito",            List.of("mockito", "junit", "unit testing", "testing", "tdd"));
        SKILL_ALIASES.put("postman",            List.of("postman", "api testing", "rest client", "swagger", "api"));
        SKILL_ALIASES.put("selenium",           List.of("selenium", "automation testing", "test automation", "ui testing"));
        SKILL_ALIASES.put("jmeter",             List.of("jmeter", "apache jmeter", "load testing", "performance testing"));
        SKILL_ALIASES.put("wordpress",          List.of("wordpress", "cms", "web development", "php"));
        SKILL_ALIASES.put("kong",               List.of("kong", "kong konnect", "api gateway", "api management", "gateway"));
    }

    public JobMatchingService(ChatClient.Builder builder) {
        this.chatClient = builder.build();
    }

    public List<JobMatch> scoreAndRankJobs(List<JobMatch> jobs, UserProfile profile) {
        return jobs.stream()
            .map(job -> scoreJob(job, profile))
            .sorted((a, b) -> {
                long aDate = parsePostedDateMillis(a);
                long bDate = parsePostedDateMillis(b);
                if (bDate != aDate) return Long.compare(bDate, aDate);
                return Integer.compare(b.getMatchScore(), a.getMatchScore());
            })
            .collect(Collectors.toList());
    }

    private JobMatch scoreJob(JobMatch job, UserProfile profile) {
        List<String> skills = profile.getSkills() == null ? List.of() : profile.getSkills();

        String jdText = job.getJobDescription() == null ? "" : job.getJobDescription();
        // Normalize haystack: lowercase, collapse whitespace
        String rawHaystack = (jdText + " " + job.getTitle() + " " + job.getCompany() + " " + job.getLocation())
            .toLowerCase()
            .replaceAll("[\\-_/]", " ")   // normalize separators
            .replaceAll("\\s+", " ");

        List<String> matched = new ArrayList<>();
        List<String> missing = new ArrayList<>();

        for (String s : skills) {
            if (s == null) continue;
            String skill = s.trim();
            if (skill.isEmpty()) continue;

            if (skillFoundInHaystack(skill, rawHaystack)) {
                matched.add(skill);
            } else {
                missing.add(skill);
            }
        }

        int skillsScore = 0;
        if (!skills.isEmpty()) {
            skillsScore = (int) Math.round((matched.size() * 100.0) / skills.size());
        }

        int expScore      = computeExperienceScore(rawHaystack, profile);
        int fullTimeScore = computeFullTimeScore(rawHaystack);

        int combinedScore = (int) Math.round(
            (skillsScore * 0.80) +
            (expScore    * 0.15) +
            (fullTimeScore * 0.05)
        );

        job.setMatchScore(Math.min(combinedScore, 100));
        job.setMatchedSkills(dedup(matched));
        job.setMissingSkills(dedup(missing));
        return job;
    }

    /**
     * Fuzzy skill match:
     * 1. Check all known aliases for this skill
     * 2. Whole-word / whole-token match to avoid false positives (e.g. "sql" in "nosql")
     */
    private boolean skillFoundInHaystack(String skill, String haystack) {
        String skillLower = skill.toLowerCase().replaceAll("[\\-_/]", " ").trim();

        // Get alias list (includes the skill itself)
        List<String> aliases = SKILL_ALIASES.getOrDefault(skillLower,
            List.of(skillLower));

        for (String alias : aliases) {
            if (containsToken(haystack, alias)) return true;
        }
        return false;
    }

    /**
     * Token-aware contains: wraps the term in word-boundary regex
     * so "sql" doesn't match inside "nosql" or "mysql" unless intended.
     */
    private boolean containsToken(String haystack, String term) {
        if (term == null || term.isBlank()) return false;
        // For multi-word terms just do plain contains (word boundaries don't help)
        if (term.contains(" ")) {
            return haystack.contains(term);
        }
        // Single-word: use word boundary
        try {
            Pattern p = Pattern.compile("\\b" + Pattern.quote(term) + "\\b");
            return p.matcher(haystack).find();
        } catch (Exception e) {
            return haystack.contains(term);
        }
    }

    private int computeExperienceScore(String haystack, UserProfile profile) {
        String level = profile.getExperienceLevel() == null ? "" : profile.getExperienceLevel().toLowerCase();
        int years = profile.getYearsOfExperience();

        Pattern range = Pattern.compile("(\\d+)\\s*[-–]\\s*(\\d+)\\s*(?:\\+?\\s*)?(?:years|yrs)");
        Matcher m = range.matcher(haystack);
        if (m.find()) {
            int min = Integer.parseInt(m.group(1));
            int max = Integer.parseInt(m.group(2));
            return (years >= min && years <= max) ? 100 : 35;
        }

        Pattern single = Pattern.compile("(\\d+)\\s*(?:\\+\\s*)?(?:years|yrs)");
        Matcher m2 = single.matcher(haystack);
        if (m2.find()) {
            int required = Integer.parseInt(m2.group(1));
            boolean looksLikePlus = haystack.contains(required + "+ years") || haystack.contains(required + "+ yrs");
            if (looksLikePlus) return years >= required ? 100 : 35;
            return Math.abs(years - required) <= 1 ? 100 : 40;
        }

        if (!level.isBlank()) {
            if (level.contains("fresher") && (haystack.contains("fresher") || haystack.contains("0-1"))) return 100;
            if (level.contains("junior")  && (haystack.contains("junior")  || haystack.contains("entry level") || haystack.contains("associate"))) return 100;
            if (level.contains("mid")     && (haystack.contains("mid")     || haystack.contains("mid-level") || haystack.contains("intermediate"))) return 100;
            if (level.contains("senior")  && (haystack.contains("senior")  || haystack.contains("lead") || haystack.contains("sr."))) return 100;
        }

        boolean mentionsLevel =
            haystack.contains("fresher") || haystack.contains("junior") || haystack.contains("associate") ||
            haystack.contains("mid")     || haystack.contains("senior") || haystack.contains("lead");
        return mentionsLevel ? 45 : 65;
    }

    private int computeFullTimeScore(String haystack) {
        boolean fullTime = haystack.contains("full-time") || haystack.contains("full time") || haystack.contains("fulltime");
        return fullTime ? 100 : 65;
    }

    private List<String> dedup(List<String> list) {
        if (list == null) return List.of();
        return list.stream().filter(Objects::nonNull).distinct().collect(Collectors.toList());
    }

    private long parsePostedDateMillis(JobMatch job) {
        if (job == null || job.getPostedDate() == null) return 0L;
        String s = job.getPostedDate();
        try { return java.time.Instant.parse(s).toEpochMilli(); } catch (Exception ignored) {}
        try {
            long v = Long.parseLong(s.trim());
            return v < 10_000_000_000L ? v * 1000L : v;
        } catch (Exception ignored) { return 0L; }
    }

    public String generateCoverLetter(JobMatch job, UserProfile profile) {
        List<String> skills = profile.getSkills() == null ? List.of() : profile.getSkills();
        String prompt = "Write a short, professional cover letter (3 paragraphs, max 200 words).\n"
            + "Do NOT use generic phrases like 'I am writing to express my interest'.\n"
            + "Be specific, confident, and match the job requirements directly.\n\n"
            + "CANDIDATE NAME: "    + (profile.getFullName()    != null ? profile.getFullName()    : "Candidate") + "\n"
            + "CANDIDATE ROLE: "    + (profile.getCurrentRole() != null ? profile.getCurrentRole() : "Software Engineer") + "\n"
            + "CANDIDATE SKILLS: "  + String.join(", ", skills) + "\n"
            + "YEARS EXPERIENCE: "  + profile.getYearsOfExperience() + "\n"
            + "CANDIDATE SUMMARY: " + (profile.getSummary()    != null ? profile.getSummary()     : "") + "\n\n"
            + "JOB TITLE: "         + job.getTitle()   + "\n"
            + "COMPANY: "           + job.getCompany() + "\n"
            + "JOB DESCRIPTION: "   + (job.getJobDescription() != null ? job.getJobDescription() : "") + "\n\n"
            + "Write the cover letter directly, starting with 'Dear Hiring Manager,'";
        try {
            return chatClient.prompt().user(prompt).call().content();
        } catch (Exception e) {
            String name     = profile.getFullName()    != null ? profile.getFullName()    : "Candidate";
            String role     = profile.getCurrentRole() != null ? profile.getCurrentRole() : "Software Engineer";
            String company  = job.getCompany()         != null ? job.getCompany()         : "";
            return "Dear Hiring Manager,\n\n"
                + "I am applying for the " + job.getTitle() + " role at " + company + ".\n"
                + "As a " + role + " with " + profile.getYearsOfExperience() + " years of experience, I bring skills in "
                + String.join(", ", skills) + ".\n\n"
                + "I am excited about this opportunity and confident I can contribute from day one.\n\n"
                + "Sincerely,\n" + name;
        }
    }
}