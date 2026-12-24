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

    /** How many of the profile's first-listed skills count as "core" for the relevance check. */
    private static final int CORE_SKILL_COUNT = 3;
    /** Highest score a job can get when it mentions none of the core skills. */
    private static final int NO_CORE_SKILL_CAP = 25;
    /** "3 years", "3-5 years", "3+ yrs": group 1 is the lower number. */
    private static final Pattern YEARS_PATTERN =
        Pattern.compile("(\\d+)\\s*(?:(?:[-–]|to)\\s*\\d+\\s*)?\\+?\\s*(?:years|yrs)");

    // ── Alias map: candidate skill → all JD variants that should match ──────
    private static final Map<String, List<String>> SKILL_ALIASES = new LinkedHashMap<>();
    static {
        SKILL_ALIASES.put("java",               List.of("java", "core java", "java developer", "java programming", "java 8", "java 11", "java 17", "java 21", "jdk"));
        SKILL_ALIASES.put("core java",          List.of("core java", "java", "java se", "java standard edition"));
        SKILL_ALIASES.put("spring boot",        List.of("spring boot", "springboot", "spring-boot", "spring boot framework", "spring framework", "spring"));
        SKILL_ALIASES.put("spring",             List.of("spring", "spring framework", "spring boot", "springboot", "spring mvc", "spring core"));
        SKILL_ALIASES.put("spring mvc",         List.of("spring mvc", "springmvc", "spring web mvc", "spring framework", "spring boot"));
        SKILL_ALIASES.put("spring security",    List.of("spring security", "springsecurity", "spring-security", "oauth", "jwt"));
        SKILL_ALIASES.put("spring data jpa",    List.of("spring data jpa", "spring data", "jpa", "hibernate", "orm", "spring jpa"));
        SKILL_ALIASES.put("hibernate",          List.of("hibernate", "jpa", "spring data jpa", "orm", "object relational mapping"));
        SKILL_ALIASES.put("jpa",                List.of("jpa", "hibernate", "spring data jpa", "orm"));
        SKILL_ALIASES.put("rest apis",          List.of("rest api", "rest apis", "restful", "restful api", "rest", "rest services", "api development", "web services", "rest web services", "http api", "openapi", "swagger"));
        SKILL_ALIASES.put("rest api design",    List.of("rest api design", "restful design", "api design", "openapi", "swagger", "rest api", "restful api"));
        SKILL_ALIASES.put("openapi",            List.of("openapi", "swagger", "open api", "api documentation", "rest api"));
        SKILL_ALIASES.put("microservices",      List.of("microservices", "micro services", "microservice", "micro-services", "distributed systems", "service oriented"));
        SKILL_ALIASES.put("kafka",              List.of("kafka", "apache kafka", "kafka streams", "event streaming", "event hub", "event driven"));
        SKILL_ALIASES.put("docker",             List.of("docker", "containerization", "containers", "dockerfile", "docker compose", "container"));
        SKILL_ALIASES.put("kubernetes",         List.of("kubernetes", "k8s", "aks", "eks", "gke", "container orchestration", "azure kubernetes", "kubectl"));
        SKILL_ALIASES.put("azure",              List.of("azure", "microsoft azure", "azure cloud", "azure devops", "azure services", "aks", "azure event hub", "azure application gateway"));
        SKILL_ALIASES.put("aws",                List.of("aws", "amazon web services", "amazon aws", "ec2", "s3", "lambda", "amazon cloud"));
        SKILL_ALIASES.put("mysql",              List.of("mysql", "my sql", "sql", "mariadb"));
        SKILL_ALIASES.put("sql",                List.of("sql", "mysql", "postgresql", "oracle", "mssql", "database query", "rdbms"));
        SKILL_ALIASES.put("git",                List.of("git", "github", "gitlab", "bitbucket", "version control", "source control", "scm"));
        SKILL_ALIASES.put("ci/cd",              List.of("ci/cd", "cicd", "ci cd", "continuous integration", "continuous deployment", "continuous delivery", "github actions", "jenkins", "azure devops", "devops"));
        SKILL_ALIASES.put("jenkins",            List.of("jenkins", "ci/cd", "continuous integration", "github actions"));
        SKILL_ALIASES.put("multithreading",     List.of("multithreading", "multi threading", "multi-threading", "concurrent", "concurrency", "thread", "java concurrency", "executor"));
        SKILL_ALIASES.put("jdbc",               List.of("jdbc", "java database connectivity", "database connectivity"));
        SKILL_ALIASES.put("servlets",           List.of("servlets", "servlet", "java servlet", "jsp", "java web"));
        SKILL_ALIASES.put("jsp",                List.of("jsp", "java server pages", "servlets", "java web"));
        SKILL_ALIASES.put("tomcat",             List.of("tomcat", "apache tomcat", "servlet container"));
        SKILL_ALIASES.put("maven",              List.of("maven", "apache maven", "build tool", "gradle", "build"));
        SKILL_ALIASES.put("gradle",             List.of("gradle", "build tool", "maven", "build"));
        SKILL_ALIASES.put("ci cd",              SKILL_ALIASES.get("ci/cd"));
        SKILL_ALIASES.put("react.js",           List.of("react", "reactjs", "react js", "react.js"));
        SKILL_ALIASES.put("react js",           List.of("react", "reactjs", "react js", "react.js"));
        SKILL_ALIASES.put("javascript",         List.of("javascript", "js", "es6", "ecmascript"));
        SKILL_ALIASES.put("typescript",         List.of("typescript", "ts", "javascript", "js"));
        SKILL_ALIASES.put("html5",              List.of("html", "html5", "html 5", "frontend", "web development"));
        SKILL_ALIASES.put("css3",               List.of("css", "css3", "css 3", "styling", "frontend"));
        SKILL_ALIASES.put("html",               List.of("html", "html5", "frontend", "web"));
        SKILL_ALIASES.put("css",                List.of("css", "css3", "sass", "scss", "styling"));
        SKILL_ALIASES.put("bootstrap",          List.of("bootstrap", "ui framework", "css framework", "responsive design"));
        SKILL_ALIASES.put("jira",               List.of("jira", "atlassian", "project management", "agile", "scrum", "issue tracking"));
        SKILL_ALIASES.put("sdlc",               List.of("sdlc", "software development lifecycle", "software development life cycle", "agile", "scrum", "waterfall"));
        SKILL_ALIASES.put("agile",              List.of("agile", "scrum", "kanban", "sprint", "sdlc", "jira"));
        SKILL_ALIASES.put("junit",              List.of("junit", "junit5", "unit testing", "tdd", "mockito"));
        SKILL_ALIASES.put("mockito",            List.of("mockito", "junit", "unit testing", "tdd"));
        SKILL_ALIASES.put("postman",            List.of("postman", "api testing", "rest client", "swagger"));
        SKILL_ALIASES.put("selenium",           List.of("selenium", "automation testing", "test automation", "ui testing"));
        SKILL_ALIASES.put("jmeter",             List.of("jmeter", "apache jmeter", "load testing", "performance testing"));
        SKILL_ALIASES.put("wordpress",          List.of("wordpress", "cms", "web development", "php"));
        SKILL_ALIASES.put("kong",               List.of("kong", "kong konnect", "api gateway", "api management", "gateway"));
    }

    /** Experience window the candidate is looking for (years). Defaults: 3 to 4. */
    @org.springframework.beans.factory.annotation.Value("${app.user.exp-min:3}") private int expMin = 3;
    @org.springframework.beans.factory.annotation.Value("${app.user.exp-max:4}") private int expMax = 4;

    public JobMatchingService(ChatClient.Builder builder) {
        this.chatClient = builder.build();
    }

    public List<JobMatch> scoreAndRankJobs(List<JobMatch> jobs, UserProfile profile) {
        return jobs.stream()
            .map(job -> scoreJob(job, profile))
            .sorted((a, b) -> {
                int byScore = Integer.compare(b.getMatchScore(), a.getMatchScore());
                if (byScore != 0) return byScore;
                return Long.compare(parsePostedDateMillis(b), parsePostedDateMillis(a));
            })
            .collect(Collectors.toList());
    }

    /** Rule-based score of a single job (fills matchScore / matchedSkills / missingSkills). No AI call. */
    public JobMatch scoreOne(JobMatch job, UserProfile profile) {
        return scoreJob(job, profile);
    }

    private JobMatch scoreJob(JobMatch job, UserProfile profile) {
        List<String> skills = profile.getSkills() == null ? List.of() : profile.getSkills();

        String jdText = job.getJobDescription() == null ? "" : job.getJobDescription();
        // Normalize haystack: lowercase, collapse whitespace
        // Company / location are deliberately left out: "Java Ltd" or a city name must not count as a skill hit.
        String rawHaystack = (jdText + " " + job.getTitle())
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
            } else if (!ProfileFocus.isGeneric(skill)) {
                missing.add(skill);       // Git/Agile/HTML etc. are never worth flagging as "missing"
            }
        }

        // Score against the resume's main skills, weighted by how much the resume leans on each one.
        Map<String, Integer> weights = ProfileFocus.weights(profile);
        List<String> focus = new ArrayList<>(weights.keySet());
        focus = focus.subList(0, Math.min(10, focus.size()));
        int skillsScore = 0;
        if (!focus.isEmpty()) {
            // A posting never lists everything on a resume: a job that covers the weight of the 5 heaviest
            // skills is a full match, even if it hits others among the top 10 instead.
            int total = 0, hit = 0;
            for (int i = 0; i < focus.size(); i++) {
                int w = weights.get(focus.get(i));
                if (i < 5) total += w;
                if (skillFoundInHaystack(focus.get(i), rawHaystack)) hit += w;
            }
            skillsScore = (int) Math.min(100, Math.round(Math.min(hit, total) * 100.0 / total));
        } else if (!skills.isEmpty()) {
            int denom = Math.min(skills.size(), 6);
            skillsScore = (int) Math.min(100, Math.round((matched.size() * 100.0) / denom));
        }

        long ownHits = profile.getUserSkills() == null ? 0
            : profile.getUserSkills().stream().filter(s -> skillFoundInHaystack(s, rawHaystack)).count();
        skillsScore = (int) Math.min(100, skillsScore + 25 * ownHits);

        // Experience / full-time checks need the original hyphens ("3-5 years", "full-time"),
        // which rawHaystack has already stripped.
        String plainHaystack = (jdText + " " + job.getTitle()).toLowerCase().replaceAll("\\s+", " ");
        int expScore      = computeExperienceScore(plainHaystack, profile);
        int fullTimeScore = computeFullTimeScore(plainHaystack);

        int combinedScore = (int) Math.round(
            (skillsScore * 0.80) +
            (expScore    * 0.15) +
            (fullTimeScore * 0.05)
        );

        // Experience gate: a job that asks for far more years than the candidate has must not rank high,
        // however many skills happen to match.
        boolean expGated = false;
        int requiredYears = requiredYears(plainHaystack);
        int candidateYears = profile.getYearsOfExperience();
        if (requiredYears > 0 && candidateYears > 0) {
            int gap = requiredYears - candidateYears;
            if (gap >= 3)    { combinedScore = Math.min((int) Math.round(combinedScore * 0.4), 40); expGated = true; }
            else if (gap == 2) combinedScore = (int) Math.round(combinedScore * 0.65);
            else if (gap == 1) combinedScore = (int) Math.round(combinedScore * 0.9);
        }

        // Core-skill gate: if the job mentions none of the candidate's top skills (listed first on the
        // profile), it is a different kind of role (e.g. a database-admin job), so cap its score.
        List<String> coreSkills = focus.subList(0, Math.min(CORE_SKILL_COUNT, focus.size()));
        boolean coreHit = ownHits > 0 || coreSkills.isEmpty()
            || coreSkills.stream().anyMatch(s -> skillFoundInHaystack(s.trim(), rawHaystack));
        if (!coreHit) combinedScore = Math.min(combinedScore, NO_CORE_SKILL_CAP);

        // Framework anchor: if the resume is built around a framework (Spring Boot, React...) but the job never
        // mentions it, the job only shares generic infrastructure skills (cloud, Docker...) - it is not the same role.
        String anchor = focus.stream().filter(s -> FRAMEWORKS.contains(s.trim().toLowerCase())).findFirst().orElse(null);
        if (anchor != null && ownHits == 0 && !skillFoundInHaystack(anchor, rawHaystack)) {
            combinedScore = (int) Math.round(combinedScore * 0.75);
        }

        String level = profile.getExperienceLevel() == null ? "" : profile.getExperienceLevel().toLowerCase();
        String title = job.getTitle() == null ? "" : job.getTitle().toLowerCase();

        // Title relevance: a Data/QA/Support/Sales/DevOps title is a different job even when the description
        // name-drops the same tools; a title naming the candidate's own stack is a stronger signal than the body.
        boolean titleHasStack = focus.stream().limit(6).anyMatch(s -> skillFoundInHaystack(s, title.replaceAll("[\\-_/]", " ")));
        if (OFF_ROLE_TITLE.matcher(title).find() && !titleHasStack) combinedScore = (int) Math.round(combinedScore * 0.6);
        else if (titleHasStack && !expGated) combinedScore = Math.min(100, combinedScore + 5);

        // Seniority mismatch: compare the title's level with the candidate's level
        boolean seniorTitle = SENIOR_TITLE.matcher(title).find();
        boolean topTitle = TOP_TITLE.matcher(title).find();
        boolean juniorTitle = JUNIOR_TITLE.matcher(title).find();
        if ((level.contains("junior") || level.contains("fresher")) && (seniorTitle || topTitle)) combinedScore = (int) Math.round(combinedScore * 0.6);
        if (level.contains("mid")) {
            if (topTitle) combinedScore = (int) Math.round(combinedScore * 0.6);            // Staff / Principal / Architect / Manager
            else if (seniorTitle) {                                                          // Senior / Lead
                int statedYears = requiredYears(plainHaystack);
                boolean fitsYears = statedYears > 0 && statedYears <= candidateYears;
                combinedScore = (int) Math.round(combinedScore * (fitsYears ? 0.85 : 0.55)); // no proof it fits: strong penalty
            }
        }
        if (level.contains("senior") && juniorTitle) combinedScore = (int) Math.round(combinedScore * 0.6);

        // Experience-only eligibility: the posting must fit the candidate's calculated experience.
        // It is dropped (score 0) when it asks for more years than the candidate has, or its range tops out 2+ years below it.
        if (candidateYears > 0) {
            Integer min = job.getMinYears();
            int req = requiredYears(plainHaystack);
            if (min != null && min > 0) req = req == 0 ? min : Math.min(req, min);
            // Target window (default 3-4 years): only openings for exactly this experience are shown.
            int lo = Math.min(expMin, candidateYears), hi = Math.max(expMax, 0) == 0 ? candidateYears : Math.min(expMax, Math.max(candidateYears, expMin));
            boolean tooSenior = req > hi;                       // "5+ years" is not for 3-4 years
            int rangeMax = maxYearsInRange(plainHaystack);
            boolean tooJunior = (rangeMax > 0 && rangeMax < lo) || (rangeMax == 0 && req > 0 && req < lo - 1);   // "1-2 years", "0-1 years", "1+ years"
            if (tooSenior || tooJunior) combinedScore = 0;
            else if (req >= lo && req <= hi && (rangeMax == 0 || rangeMax >= lo))
                combinedScore = Math.min(100, combinedScore + 8);                              // states a 3-4 year requirement
            else if (rangeMax == 0 && req > 0 && req < lo) combinedScore = (int) Math.round(combinedScore * 0.85);   // "2+ years"
        }

        job.setMatchScore(Math.min(combinedScore, 100));
        job.setMatchedSkills(dedup(matched));
        job.setMissingSkills(dedup(missing));
        return job;
    }

    /** Ways of writing the same technology. */
    private static final List<List<String>> SPELLINGS = List.of(
        List.of("react", "reactjs", "react.js", "react js"),
        List.of("node", "nodejs", "node.js", "node js"),
        List.of("vue", "vuejs", "vue.js", "vue js"),
        List.of("angular", "angularjs", "angular.js"),
        List.of("kubernetes", "k8s"),
        List.of("postgres", "postgresql"),
        List.of("springboot", "spring boot"));

    /** True when the text mentions the skill (or a known spelling of it). */
    boolean mentions(String text, String skill) {
        return skillFoundInHaystack(skill, text.toLowerCase().replaceAll("[\\-_/]", " ").replaceAll("\\s+", " "));
    }

    /**
     * Fuzzy skill match:
     * 1. Check all known aliases for this skill
     * 2. Whole-word / whole-token match to avoid false positives (e.g. "sql" in "nosql")
     */
    private boolean skillFoundInHaystack(String skill, String haystack) {
        String skillLower = skill.toLowerCase().replaceAll("[\\-_/]", " ").trim();

        for (List<String> spellings : SPELLINGS)
            if (spellings.contains(skillLower))
                for (String spelling : spellings) if (containsToken(haystack, spelling)) return true;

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
        // Single-word: use word boundary (compiled once per term, not once per job)
        try {
            Pattern p = TOKEN_PATTERNS.computeIfAbsent(term, t -> Pattern.compile(t.length() == 1
                // a lone letter ("r", "c") must stand alone: not "r&d", "r.k." or "c's"
                ? "(?<![a-z0-9&.'])" + Pattern.quote(t) + "(?![a-z0-9+#&'’]|\\.[a-z])" :
                // lookarounds, not \\b: "c++", "c#" and ".net" start or end with a non-word character
                (Character.isLetterOrDigit(t.charAt(0)) ? "(?<![a-z0-9])" : "") + Pattern.quote(t) + "(?![a-z0-9+#])"));
            return p.matcher(haystack).find();
        } catch (Exception e) {
            return haystack.contains(term);
        }
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, Pattern> TOKEN_PATTERNS =
        new java.util.concurrent.ConcurrentHashMap<>();
    private static final Pattern SENIOR_TITLE = Pattern.compile("\\b(senior|sr|lead|sde ?3|sde ?iii|iii|engineer 3|iv|sde ?4)\\b");
    private static final Pattern TOP_TITLE = Pattern.compile("\\b(principal|staff|architect|manager|head|director|vp|distinguished)\\b");
    private static final Pattern OFF_ROLE_TITLE = Pattern.compile(
        "\\b(data engineer|big data|data scientist|data analyst|analyst|qa|sdet|test|tester|quality|support|technical services|" +
        "sales|solutions? (?:engineer|architect|consultant)|customer|devops|sre|site reliability|security analyst|" +
        "machine learning|ml engineer|android|ios|mobile|embedded|firmware|network|sap|salesforce|consultant|recruiter|designer|writer)\\b");
    private static final Set<String> FRAMEWORKS = Set.of("spring boot", "spring", "react.js", "react", "angular", "django",
        "flask", "fastapi", "node.js", "express", ".net", "asp.net", "laravel", "vue.js");
    private static final Pattern JUNIOR_TITLE = Pattern.compile("\\b(junior|jr|intern|trainee|fresher|entry)\\b");

    private int computeExperienceScore(String haystack, UserProfile profile) {
        String level = profile.getExperienceLevel() == null ? "" : profile.getExperienceLevel().toLowerCase();
        int years = profile.getYearsOfExperience();

        Pattern range = Pattern.compile("(\\d+)\\s*(?:[-–]|to)\\s*(\\d+)\\s*(?:\\+?\\s*)?(?:years|yrs)");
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

    /**
     * Minimum years of experience the posting asks for, or 0 if it does not say.
     * Only counts "N years" / "N-M years" / "N+ years" mentioned next to the word "experience"
     * (so "founded 20 years ago" is ignored). General experience ("5+ years of software engineering experience", "Developer 5+ Years") wins over
     * skill-specific mentions; otherwise the lowest minimum.
     */
    private static final Pattern OVERALL_BEFORE = Pattern.compile("(developer|engineer|programmer|architect|analyst|consultant|lead)\\s*$");
    private static final Pattern OVERALL_AFTER = Pattern.compile(
        "^\\s*(?:of|in)?\\s*(?:relevant|total|overall|professional|hands.?on|industry|it)?\\s*(?:software|engineering|development|programming|java|backend|full.?stack|it)\\b[^.]{0,25}experience");

    static int requiredYears(String text) {
        if (text == null || text.isBlank()) return 0;
        Matcher m = YEARS_PATTERN.matcher(text);
        int anyMin = 0, overall = 0;
        while (m.find()) {
            int from = Math.max(0, m.start() - 40);
            int to = Math.min(text.length(), m.end() + 40);
            String around = text.substring(from, to);
            String before = text.substring(Math.max(0, m.start() - 30), m.start());
            boolean mentionsExp = around.contains("experience") || around.contains(" exp");
            // "Java Full stack Developer 5+ Years": a role label followed by the years
            boolean roleLabel = OVERALL_BEFORE.matcher(before).find();
            if (!mentionsExp && !roleLabel) continue;
            int min = Integer.parseInt(m.group(1));
            if (min <= 0 || min > 30) continue;
            anyMin = (anyMin == 0) ? min : Math.min(anyMin, min);
            // total / general experience ("5+ years of software engineering experience") is the real bar;
            // skill-specific mentions ("4+ years with React") are smaller and must not lower it
            if (roleLabel || OVERALL_AFTER.matcher(text.substring(m.end(), Math.min(text.length(), m.end() + 45))).find())
                overall = Math.max(overall, min);
        }
        return overall > 0 ? overall : anyMin;
    }

    private static final Pattern YEARS_RANGE = Pattern.compile("(\\d+)\\s*(?:[-–]|to)\\s*(\\d+)\\s*\\+?\\s*(?:years|yrs)");

    /** Upper end of an "N-M years" experience range mentioned next to "experience", or 0. */
    static int maxYearsInRange(String text) {
        if (text == null) return 0;
        Matcher m = YEARS_RANGE.matcher(text);
        int best = 0;
        while (m.find()) {
            String around = text.substring(Math.max(0, m.start() - 40), Math.min(text.length(), m.end() + 40));
            if (!around.contains("experience") && !around.contains(" exp")) continue;
            int max = Integer.parseInt(m.group(2));
            if (max > 0 && max <= 30) best = Math.max(best, max);
        }
        return best;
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

    /** The model is asked for {"letter": "..."}; a plain-text reply is used as it is. */
    static String letterText(String reply) {
        if (reply == null) return "";
        try {
            var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(reply);
            if (node.path("letter").isTextual()) return node.path("letter").asText().trim();
        } catch (Exception notJson) { /* plain text */ }
        return reply.trim();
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
            + "The letter starts with 'Dear Hiring Manager,'.\n"
            + "Reply as JSON with a single string field: {\"letter\": \"<the whole letter>\"}";
        try {
            return letterText(chatClient.prompt().user(prompt).call().content());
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
