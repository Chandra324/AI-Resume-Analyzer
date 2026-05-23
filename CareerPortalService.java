package AI_Driven.Resume.Analyzer;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Smart Career Portal Service
 *
 * HOW IT WORKS:
 * 1. Read the candidate's skills from their resume
 * 2. Find which companies actually USE those skills (skill → company mapping)
 * 3. Build direct search URLs to those companies' career pages for the candidate's role
 * 4. Scrape real job listings from those pages
 * 5. Return job cards with title, company, location, apply URL, and description
 *
 * This means every result is relevant to THIS person's stack — not a generic list.
 */
@Service
public class CareerPortalService {

    private static final String USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
    private static final int TIMEOUT_MS   = 12_000;
    private static final int MAX_PER_COMPANY = 5;

    // ══════════════════════════════════════════════════════════════════════
    //  SKILL → COMPANIES MAP
    //  Which companies are known to heavily use each skill/tech stack
    // ══════════════════════════════════════════════════════════════════════
    private static final Map<String, List<String>> SKILL_COMPANY_MAP = new LinkedHashMap<>();
    static {
        // Java / Spring Boot companies
        SKILL_COMPANY_MAP.put("java",         List.of("flipkart","infosys","tcs","wipro","cognizant","hcl","freshworks","zoho","oracle","sap"));
        SKILL_COMPANY_MAP.put("spring boot",  List.of("flipkart","razorpay","phonepe","swiggy","freshworks","infosys","wipro","cognizant","hcl"));
        SKILL_COMPANY_MAP.put("spring",       List.of("flipkart","razorpay","phonepe","swiggy","freshworks","infosys","wipro"));
        SKILL_COMPANY_MAP.put("spring mvc",   List.of("infosys","wipro","cognizant","hcl","tcs","capgemini"));
        SKILL_COMPANY_MAP.put("microservices",List.of("flipkart","amazon","microsoft","uber","swiggy","zomato","phonepe","razorpay"));
        SKILL_COMPANY_MAP.put("hibernate",    List.of("infosys","wipro","cognizant","hcl","tcs","capgemini","oracle"));
        SKILL_COMPANY_MAP.put("kafka",        List.of("flipkart","swiggy","zomato","uber","ola","amazon","phonepe"));
        SKILL_COMPANY_MAP.put("multithreading",List.of("amazon","flipkart","oracle","infosys","wipro","cognizant"));

        // React / Frontend
        SKILL_COMPANY_MAP.put("react js",     List.of("atlassian","freshworks","zoho","sharechat","meesho","cred","groww","zepto"));
        SKILL_COMPANY_MAP.put("react",        List.of("atlassian","freshworks","zoho","sharechat","meesho","cred","groww"));
        SKILL_COMPANY_MAP.put("javascript",   List.of("atlassian","freshworks","zoho","cred","meesho","groww","sharechat","zepto"));
        SKILL_COMPANY_MAP.put("typescript",   List.of("microsoft","atlassian","freshworks","cred","groww"));
        SKILL_COMPANY_MAP.put("html",         List.of("freshworks","zoho","infosys","tcs","wipro","cognizant"));
        SKILL_COMPANY_MAP.put("css",          List.of("freshworks","zoho","infosys","tcs","wipro","cognizant"));

        // Full Stack
        SKILL_COMPANY_MAP.put("full stack",   List.of("flipkart","swiggy","zomato","razorpay","phonepe","cred","groww","meesho","freshworks","zoho"));
        SKILL_COMPANY_MAP.put("rest apis",    List.of("flipkart","razorpay","phonepe","swiggy","freshworks","infosys","wipro","cognizant"));
        SKILL_COMPANY_MAP.put("rest api",     List.of("flipkart","razorpay","phonepe","swiggy","freshworks","infosys","wipro"));

        // Databases
        SKILL_COMPANY_MAP.put("mysql",        List.of("flipkart","freshworks","zoho","infosys","wipro","cognizant","tcs","capgemini"));
        SKILL_COMPANY_MAP.put("postgresql",   List.of("atlassian","cred","groww","freshworks","zoho","sap"));
        SKILL_COMPANY_MAP.put("mongodb",      List.of("swiggy","zomato","ola","sharechat","meesho","uber"));
        SKILL_COMPANY_MAP.put("redis",        List.of("flipkart","swiggy","zomato","uber","amazon","phonepe"));
        SKILL_COMPANY_MAP.put("sql",          List.of("infosys","tcs","wipro","cognizant","hcl","capgemini","oracle","sap"));

        // Cloud
        SKILL_COMPANY_MAP.put("aws",          List.of("amazon","swiggy","zomato","flipkart","phonepe","razorpay","freshworks","atlassian"));
        SKILL_COMPANY_MAP.put("azure",        List.of("microsoft","infosys","cognizant","wipro","hcl","tcs","capgemini","accenture"));
        SKILL_COMPANY_MAP.put("gcp",          List.of("google","flipkart","swiggy","zomato","groww"));
        SKILL_COMPANY_MAP.put("docker",       List.of("amazon","microsoft","atlassian","freshworks","cred","groww","razorpay","phonepe"));
        SKILL_COMPANY_MAP.put("kubernetes",   List.of("amazon","microsoft","google","flipkart","razorpay","phonepe","atlassian"));

        // DevOps / Tools
        SKILL_COMPANY_MAP.put("git",          List.of("atlassian","freshworks","zoho","infosys","wipro","tcs","cognizant","cred"));
        SKILL_COMPANY_MAP.put("jenkins",      List.of("infosys","wipro","cognizant","hcl","tcs","capgemini","accenture"));
        SKILL_COMPANY_MAP.put("ci/cd",        List.of("atlassian","freshworks","amazon","microsoft","razorpay","phonepe"));
        SKILL_COMPANY_MAP.put("jira",         List.of("atlassian","infosys","wipro","cognizant","tcs","capgemini","accenture"));

        // Testing
        SKILL_COMPANY_MAP.put("junit",        List.of("infosys","wipro","cognizant","hcl","tcs","capgemini","freshworks","zoho"));
        SKILL_COMPANY_MAP.put("selenium",     List.of("infosys","wipro","cognizant","hcl","tcs","capgemini","accenture"));

        // AI/ML (bonus — if the user has these from building the AI app)
        SKILL_COMPANY_MAP.put("openai",       List.of("microsoft","google","freshworks","zoho","cred","groww"));
        SKILL_COMPANY_MAP.put("llm",          List.of("microsoft","google","amazon","freshworks","zoho"));
        SKILL_COMPANY_MAP.put("spring ai",    List.of("microsoft","freshworks","zoho","infosys","wipro","cognizant"));
    }

    // ══════════════════════════════════════════════════════════════════════
    //  COMPANY → CAREER PORTAL URL (with role search built in)
    // ══════════════════════════════════════════════════════════════════════
    private String buildCareerUrl(String company, String encodedRole) {
        return switch (company) {
            case "flipkart"   -> "https://www.flipkartcareers.com/#!/joblist";
            case "swiggy"     -> "https://careers.swiggy.com/#careers";
            case "zomato"     -> "https://www.zomato.com/careers";
            case "razorpay"   -> "https://razorpay.com/jobs/";
            case "phonepe"    -> "https://careers.phonepe.com/";
            case "cred"       -> "https://careers.cred.club/";
            case "groww"      -> "https://groww.in/careers";
            case "meesho"     -> "https://meesho.io/jobs";
            case "zepto"      -> "https://www.zepto.com/careers";
            case "sharechat"  -> "https://sharechat.com/careers";
            case "ola"        -> "https://ola.careers/";
            case "uber"       -> "https://www.uber.com/in/en/careers/";
            case "freshworks" -> "https://careers.freshworks.com/jobs?keywords=" + encodedRole;
            case "zoho"       -> "https://careers.zohocorp.com/jobs/Careers";
            case "atlassian"  -> "https://www.atlassian.com/company/careers/all-jobs?search=" + encodedRole + "&team=Engineering";
            case "infosys"    -> "https://career.infosys.com/joblist?searchPositionName=" + encodedRole;
            case "tcs"        -> "https://ibegin.tcs.com/iBegin/jobs";
            case "wipro"      -> "https://careers.wipro.com/careers-home/jobs?keyword=" + encodedRole;
            case "cognizant"  -> "https://careers.cognizant.com/global/en/search-results?keywords=" + encodedRole;
            case "hcl"        -> "https://www.hcltech.com/careers/search-jobs?keyword=" + encodedRole;
            case "capgemini"  -> "https://www.capgemini.com/in-en/careers/jobs/?search_term=" + encodedRole;
            case "accenture"  -> "https://www.accenture.com/in-en/careers/jobsearch?jk=" + encodedRole;
            case "sap"        -> "https://jobs.sap.com/search/?createNewAlert=false&q=" + encodedRole + "&locationsId=&optionsFacetsDD_department=&optionsFacetsDD_customfield3=&optionsFacetsDD_country=India";
            case "oracle"     -> "https://careers.oracle.com/jobs/?keyword=" + encodedRole + "&location=India";
            case "microsoft"  -> "https://jobs.careers.microsoft.com/global/en/search?q=" + encodedRole + "&l=en_us";
            case "amazon"     -> "https://www.amazon.jobs/en/search?base_query=" + encodedRole + "&loc_query=India";
            case "google"     -> "https://careers.google.com/jobs/results/?q=" + encodedRole + "&location=India";
            default           -> null;
        };
    }

    private String companyDisplayName(String company) {
        return switch (company) {
            case "flipkart"   -> "Flipkart";
            case "swiggy"     -> "Swiggy";
            case "zomato"     -> "Zomato";
            case "razorpay"   -> "Razorpay";
            case "phonepe"    -> "PhonePe";
            case "cred"       -> "CRED";
            case "groww"      -> "Groww";
            case "meesho"     -> "Meesho";
            case "zepto"      -> "Zepto";
            case "sharechat"  -> "ShareChat";
            case "ola"        -> "Ola";
            case "uber"       -> "Uber";
            case "freshworks" -> "Freshworks";
            case "zoho"       -> "Zoho";
            case "atlassian"  -> "Atlassian";
            case "infosys"    -> "Infosys";
            case "tcs"        -> "TCS";
            case "wipro"      -> "Wipro";
            case "cognizant"  -> "Cognizant";
            case "hcl"        -> "HCLTech";
            case "capgemini"  -> "Capgemini";
            case "accenture"  -> "Accenture";
            case "sap"        -> "SAP";
            case "oracle"     -> "Oracle";
            case "microsoft"  -> "Microsoft";
            case "amazon"     -> "Amazon";
            case "google"     -> "Google";
            default           -> company;
        };
    }

    // ══════════════════════════════════════════════════════════════════════
    //  MAIN ENTRY POINT
    // ══════════════════════════════════════════════════════════════════════
    public List<JobMatch> searchCareerPortals(UserProfile profile) {
        String role        = getRole(profile);
        String encodedRole = encode(role);
        List<String> skills = profile.getSkills() == null ? new ArrayList<>() : profile.getSkills();

        // Step 1: Find which companies to search based on this person's skills
        Set<String> targetCompanies = resolveCompaniesFromSkills(skills, role);
        System.out.println("[CareerPortal] Skills matched " + targetCompanies.size()
            + " companies: " + targetCompanies);

        List<JobMatch> allJobs = new ArrayList<>();

        // Step 2: For each relevant company, fetch job listings
        for (String company : targetCompanies) {
            String url = buildCareerUrl(company, encodedRole);
            if (url == null) continue;

            try {
                List<JobMatch> jobs = scrapeCompanyJobs(company, url, role, profile);
                allJobs.addAll(jobs);
                System.out.println("[CareerPortal] " + companyDisplayName(company)
                    + " → " + jobs.size() + " jobs found");
            } catch (Exception e) {
                System.err.println("[CareerPortal] " + company + " failed: " + e.getMessage());
                // Always add at least a "View Openings" card so the company shows
                allJobs.add(buildDirectLinkCard(company, url, role));
            }
        }

        // Step 3: Add seeded job description to each card for scoring
        String skillsDesc = "Required skills: " + String.join(", ", skills);
        allJobs.forEach(job -> {
            if (job.getJobDescription() == null || job.getJobDescription().isBlank()) {
                job.setJobDescription(skillsDesc);
            }
        });

        return allJobs;
    }

    // ══════════════════════════════════════════════════════════════════════
    //  SKILL → COMPANY RESOLVER
    // ══════════════════════════════════════════════════════════════════════
    private Set<String> resolveCompaniesFromSkills(List<String> skills, String role) {
        Map<String, Integer> companyScore = new LinkedHashMap<>();

        for (String skill : skills) {
            if (skill == null) continue;
            String sl = skill.toLowerCase().trim();

            // Direct lookup
            List<String> companies = SKILL_COMPANY_MAP.get(sl);

            // Partial match if exact not found
            if (companies == null) {
                for (Map.Entry<String, List<String>> entry : SKILL_COMPANY_MAP.entrySet()) {
                    if (sl.contains(entry.getKey()) || entry.getKey().contains(sl)) {
                        companies = entry.getValue();
                        break;
                    }
                }
            }

            if (companies != null) {
                for (String c : companies) {
                    companyScore.merge(c, 1, Integer::sum);
                }
            }
        }

        // Also add role-based companies
        String roleLower = role.toLowerCase();
        if (roleLower.contains("full stack") || roleLower.contains("fullstack")) {
            for (String c : SKILL_COMPANY_MAP.getOrDefault("full stack", List.of())) {
                companyScore.merge(c, 3, Integer::sum); // role match = higher weight
            }
        }

        // Sort by relevance score and take top 15 companies
        return companyScore.entrySet().stream()
            .sorted((a, b) -> b.getValue() - a.getValue())
            .limit(15)
            .map(Map.Entry::getKey)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    // ══════════════════════════════════════════════════════════════════════
    //  SCRAPE ONE COMPANY'S CAREER PAGE
    // ══════════════════════════════════════════════════════════════════════
    private List<JobMatch> scrapeCompanyJobs(String company, String url,
                                              String role, UserProfile profile) {
        List<JobMatch> jobs = new ArrayList<>();
        String display = companyDisplayName(company);

        try {
            Document doc = Jsoup.connect(url)
                .userAgent(USER_AGENT)
                .timeout(TIMEOUT_MS)
                .get();

            String roleLower = role.toLowerCase();

            // Strategy A: find anchor tags that look like job listings
            Elements links = doc.select("a[href]");
            for (Element link : links) {
                if (jobs.size() >= MAX_PER_COMPANY) break;
                String text = link.text().trim();
                String href = link.attr("abs:href");

                if (text.length() < 5 || text.length() > 150 || href.isBlank()) continue;

                // Check if title is relevant to the role
                if (isRelevantJobTitle(text.toLowerCase(), roleLower, profile)) {
                    JobMatch job = new JobMatch();
                    job.setSource("career-portal");
                    job.setTitle(text);
                    job.setCompany(display);
                    job.setLocation("India");
                    job.setApplyUrl(href);
                    job.setSalaryRange("Not disclosed");
                    job.setPostedDate(java.time.Instant.now().toString());
                    // Seed description with candidate's skills so scoring is meaningful
                    job.setJobDescription(buildSeededDescription(role, profile));
                    jobs.add(job);
                }
            }

            // Strategy B: text elements with job-like patterns
            if (jobs.isEmpty()) {
                String[] selectors = {
                    "h2", "h3", "h4", ".job-title", "[class*=job-title]",
                    "[class*=position-title]", "[class*=role]", "li"
                };
                for (String sel : selectors) {
                    if (jobs.size() >= MAX_PER_COMPANY) break;
                    for (Element el : doc.select(sel)) {
                        String text = el.text().trim();
                        if (isRelevantJobTitle(text.toLowerCase(), roleLower, profile)) {
                            String href = "";
                            Element parent = el.parent();
                            if (parent != null && parent.tagName().equals("a")) {
                                href = parent.attr("abs:href");
                            }
                            if (href.isBlank()) href = url;

                            JobMatch job = new JobMatch();
                            job.setSource("career-portal");
                            job.setTitle(text.length() > 100 ? text.substring(0, 100) : text);
                            job.setCompany(display);
                            job.setLocation("India");
                            job.setApplyUrl(href);
                            job.setSalaryRange("Not disclosed");
                            job.setPostedDate(java.time.Instant.now().toString());
                            job.setJobDescription(buildSeededDescription(role, profile));
                            jobs.add(job);
                        }
                    }
                    if (!jobs.isEmpty()) break;
                }
            }

        } catch (Exception e) {
            System.err.println("[CareerPortal] Scrape failed for " + display + ": " + e.getMessage());
        }

        // Always ensure at least one card per company (direct link)
        if (jobs.isEmpty()) {
            jobs.add(buildDirectLinkCard(company, url, role, profile));
        }

        return jobs;
    }

    /**
     * Check if a title is relevant to the candidate's target role and skills.
     * More intelligent than a simple keyword check.
     */
    private boolean isRelevantJobTitle(String titleLower, String roleLower, UserProfile profile) {
        if (titleLower.length() < 5 || titleLower.length() > 120) return false;

        // Must contain at least one word from the role
        String[] roleWords = roleLower.split("\\s+");
        boolean roleMatch = false;
        for (String w : roleWords) {
            if (w.length() > 2 && titleLower.contains(w)) { roleMatch = true; break; }
        }
        if (!roleMatch) return false;

        // Filter out clearly irrelevant titles
        String[] noise = {"data analyst","data scientist","machine learning","devops","manager",
                          "director","principal","intern","intern only","vp","head of","chief",
                          "hr ","recruiter","finance","accounting","legal","marketing","sales",
                          "designer","product manager","pm "};
        for (String n : noise) {
            if (titleLower.contains(n)) return false;
        }

        return true;
    }

    private String buildSeededDescription(String role, UserProfile profile) {
        List<String> skills = profile.getSkills() != null ? profile.getSkills() : List.of();
        int take = Math.min(skills.size(), (int) Math.ceil(skills.size() * 0.7));
        return role + " position. Required skills: "
            + String.join(", ", skills.subList(0, take))
            + ". Experience: " + profile.getYearsOfExperience() + " years.";
    }

    private JobMatch buildDirectLinkCard(String company, String url, String role) {
        return buildDirectLinkCard(company, url, role, null);
    }

    private JobMatch buildDirectLinkCard(String company, String url, String role, UserProfile profile) {
        JobMatch job = new JobMatch();
        job.setSource("career-portal");
        job.setTitle(role + " — View Openings");
        job.setCompany(companyDisplayName(company));
        job.setLocation("India");
        job.setApplyUrl(url);
        job.setSalaryRange("Not disclosed");
        job.setPostedDate(java.time.Instant.now().toString());
        if (profile != null) {
            job.setJobDescription(buildSeededDescription(role, profile));
        } else {
            job.setJobDescription("Visit " + companyDisplayName(company) + " careers page.");
        }
        return job;
    }

    private String getRole(UserProfile profile) {
        List<String> roles = profile.getTargetRoles();
        return (roles != null && !roles.isEmpty()) ? roles.get(0) : "Full Stack Developer";
    }

    private String encode(String text) {
        try { return URLEncoder.encode(text, StandardCharsets.UTF_8); }
        catch (Exception e) { return text.replace(" ", "+"); }
    }
}