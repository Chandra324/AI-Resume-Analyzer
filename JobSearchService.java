package AI_Driven.Resume.Analyzer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Fetches real job listings.
 *
 * Sources:
 *  1. Adzuna API  — free, real JSON, no bot-blocking (India + US + AU)
 *  2. LinkedIn    — JSoup scrape of public search page (partial results)
 *
 * WHY NOT JSOUP FOR NAUKRI/INDEED?
 *  Both sites use Cloudflare + JavaScript rendering.
 *  JSoup is a plain HTTP client — it cannot run JS, so it gets back
 *  a blank/CAPTCHA page and finds 0 job cards.
 *  Adzuna aggregates jobs FROM Naukri, Indeed, and 50+ other boards
 *  and exposes them via a clean REST API.
 *
 * HOW TO GET A FREE ADZUNA API KEY (takes 2 minutes):
 *  1. Go to https://developer.adzuna.com/
 *  2. Sign up with email
 *  3. Copy your app_id and app_key
 *  4. Set them in application.properties:
 *       adzuna.app-id=YOUR_ID
 *       adzuna.app-key=YOUR_KEY
 */
@Service
public class JobSearchService {

    private static final String USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
    private static final int    TIMEOUT_SEC     = 15;
    private static final int    MAX_PER_SOURCE  = 10;

    @Value("${adzuna.app-id:}")
    private String adzunaAppId;

    @Value("${adzuna.app-key:}")
    private String adzunaAppKey;

    private final ObjectMapper mapper     = new ObjectMapper();
    private final HttpClient   httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(TIMEOUT_SEC))
        .followRedirects(java.net.http.HttpClient.Redirect.NORMAL)
        .build();

    // ══════════════════════════════════════════════════════════════
    //  MAIN ENTRY POINT
    // ══════════════════════════════════════════════════════════════
    public List<JobMatch> searchJobs(UserProfile profile, String platform) {
        String role     = buildRoleQuery(profile);
        String location = profile.getLocation() != null ? profile.getLocation() : "Bengaluru";

        List<JobMatch> jobs = new ArrayList<>();

        // 1. Adzuna API — best source, real job data from Naukri/Indeed/etc.
        if (!adzunaAppId.isBlank() && !adzunaAppKey.isBlank()) {
            jobs.addAll(searchAdzuna(role, "in", "India"));         // India
            jobs.addAll(searchAdzuna(role, "us", "United States")); // US
            jobs.addAll(searchAdzuna(role, "au", "Australia"));     // Australia
        } else {
            System.out.println("[JobSearch] Adzuna keys not set — skipping Adzuna. "
                + "Get free keys at https://developer.adzuna.com/ and add to application.properties");
        }

        // 2. LinkedIn — scrape public search (works partially without login)
        if ("linkedin".equals(platform) || "both".equals(platform)) {
            jobs.addAll(searchLinkedIn(role, location + ", India"));
            jobs.addAll(searchLinkedIn(role, "United States"));
        }

        return jobs;
    }

    // ══════════════════════════════════════════════════════════════
    //  ADZUNA API  (aggregates Naukri, Indeed, and 50+ job boards)
    // ══════════════════════════════════════════════════════════════
    private List<JobMatch> searchAdzuna(String role, String countryCode, String countryLabel) {
        List<JobMatch> jobs = new ArrayList<>();
        try {
            String encoded = URLEncoder.encode(role, StandardCharsets.UTF_8);
            String url = "https://api.adzuna.com/v1/api/jobs/" + countryCode + "/search/1"
                + "?app_id=" + adzunaAppId
                + "&app_key=" + adzunaAppKey
                + "&results_per_page=" + MAX_PER_SOURCE
                + "&what=" + encoded
                + "&sort_by=date"
                + "&content-type=application/json";

            System.out.println("[Adzuna-" + countryCode + "] Fetching: " + role);

            HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("User-Agent", USER_AGENT)
                .timeout(Duration.ofSeconds(TIMEOUT_SEC))
                .GET()
                .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());

            if (resp.statusCode() != 200) {
                System.err.println("[Adzuna-" + countryCode + "] HTTP " + resp.statusCode());
                return jobs;
            }

            JsonNode root = mapper.readTree(resp.body());
            JsonNode results = root.path("results");

            if (!results.isArray()) return jobs;

            for (JsonNode node : results) {
                try {
                    JobMatch job = new JobMatch();
                    job.setSource("adzuna");
                    job.setTitle(node.path("title").asText("Software Engineer"));
                    job.setCompany(node.path("company").path("display_name").asText("Company"));
                    job.setLocation(node.path("location").path("display_name").asText(countryLabel));
                    job.setApplyUrl(node.path("redirect_url").asText(""));
                    job.setJobDescription(node.path("description").asText(""));
                    job.setPostedDate(node.path("created").asText(""));
                    // Salary (Adzuna provides min/max)
                    double salMin = node.path("salary_min").asDouble(0);
                    double salMax = node.path("salary_max").asDouble(0);
                    if (salMin > 0 && salMax > 0) {
                        job.setSalaryRange("₹" + Math.round(salMin) + " – ₹" + Math.round(salMax));
                    } else {
                        job.setSalaryRange("Not disclosed");
                    }
                    if (!job.getTitle().isBlank()) jobs.add(job);
                } catch (Exception ignored) {}
            }

            System.out.println("[Adzuna-" + countryCode + "] Got " + jobs.size() + " jobs");

        } catch (Exception e) {
            System.err.println("[Adzuna-" + countryCode + "] Failed: " + e.getMessage());
        }
        return jobs;
    }

    // ══════════════════════════════════════════════════════════════
    //  LINKEDIN  (JSoup — public search page, no login)
    // ══════════════════════════════════════════════════════════════
    private List<JobMatch> searchLinkedIn(String role, String location) {
        List<JobMatch> jobs = new ArrayList<>();
        try {
            String encodedRole = URLEncoder.encode(role, StandardCharsets.UTF_8);
            String encodedLoc  = URLEncoder.encode(location, StandardCharsets.UTF_8);
            // f_E=2 = entry/junior | f_TPR=r604800 = past week
            String url = "https://www.linkedin.com/jobs/search/?keywords=" + encodedRole
                + "&location=" + encodedLoc
                + "&f_E=2&f_TPR=r604800";

            Document doc = Jsoup.connect(url)
                .userAgent(USER_AGENT)
                .timeout(TIMEOUT_SEC * 1000)
                .get();

            Elements cards = doc.select("div.base-card");
            if (cards.isEmpty()) cards = doc.select("li.result-card");

            for (Element card : cards) {
                if (jobs.size() >= MAX_PER_SOURCE) break;
                try {
                    JobMatch job = parseLinkedInCard(card, location);
                    if (job != null) jobs.add(job);
                } catch (Exception ignored) {}
            }
            System.out.println("[LinkedIn] Got " + jobs.size() + " jobs for: " + location);
        } catch (Exception e) {
            System.err.println("[LinkedIn] Failed for " + location + ": " + e.getMessage());
        }
        return jobs;
    }

    private JobMatch parseLinkedInCard(Element card, String fallbackLocation) {
        JobMatch job = new JobMatch();
        job.setSource("linkedin");

        Element titleEl = card.selectFirst("h3.base-search-card__title");
        if (titleEl == null) titleEl = card.selectFirst("h3");
        if (titleEl == null) return null;
        job.setTitle(titleEl.text().trim());
        if (job.getTitle().isBlank()) return null;

        Element compEl = card.selectFirst("h4.base-search-card__subtitle");
        if (compEl == null) compEl = card.selectFirst("h4");
        job.setCompany(compEl != null ? compEl.text().trim() : "Company");

        Element locEl = card.selectFirst("span.job-search-card__location");
        job.setLocation(locEl != null ? locEl.text().trim() : fallbackLocation);

        Element linkEl = card.selectFirst("a.base-card__full-link");
        if (linkEl == null) linkEl = card.selectFirst("a[href*=linkedin.com/jobs]");
        if (linkEl == null) linkEl = card.selectFirst("a");
        String href = linkEl != null ? linkEl.attr("abs:href") : "";
        if (href.contains("?")) href = href.substring(0, href.indexOf("?"));
        job.setApplyUrl(href);

        Element dateEl = card.selectFirst("time");
        job.setPostedDate(dateEl != null ? dateEl.attr("datetime") : "");
        job.setSalaryRange("Not disclosed");
        job.setJobDescription("");
        return job;
    }

    // ══════════════════════════════════════════════════════════════
    //  FETCH FULL JD FROM A JOB PAGE URL
    // ══════════════════════════════════════════════════════════════
    public String fetchJobDescription(String url) {
        try {
            Document doc = Jsoup.connect(url)
                .userAgent(USER_AGENT)
                .timeout(TIMEOUT_SEC * 1000)
                .get();

            String[] selectors = {
                ".job-description", "#job-description", "[class*=job-desc]",
                "[class*=jobDesc]", "[class*=description]", "#jobDescriptionText",
                "[data-automation='jobAdDetails']", "article", "main"
            };
            for (String sel : selectors) {
                String text = doc.select(sel).text();
                if (text.length() > 120) {
                    return text.length() > 2500 ? text.substring(0, 2500) : text;
                }
            }
            String body = doc.body().text();
            return body.length() > 2500 ? body.substring(0, 2500) : body;
        } catch (Exception e) {
            return "";
        }
    }

    private String buildRoleQuery(UserProfile profile) {
        List<String> roles = profile.getTargetRoles();
        if (roles != null && !roles.isEmpty()) return roles.get(0);
        return "Full Stack Developer";
    }
}