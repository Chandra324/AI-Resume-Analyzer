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
import java.time.Instant;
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
    private static final int    MAX_PER_SOURCE  = 20;
    private static final int    LINKEDIN_MAX    = 60;

    @org.springframework.beans.factory.annotation.Autowired
    private HackerNewsService hackerNews;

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
        List<String> queries = buildQueries(profile);          // derived from THIS resume, not hard-coded
        List<String> cities  = buildLocations(profile);
        System.out.println("[JobSearch] queries=" + queries + " locations=" + cities);

        List<JobMatch> jobs = new ArrayList<>();

        // 1. Adzuna API — aggregates Naukri/Indeed/etc. (needs free keys)
        boolean hasKeys = adzunaAppId != null && !adzunaAppId.isBlank()
                       && adzunaAppKey != null && !adzunaAppKey.isBlank();
        if (!"linkedin".equals(platform) && hasKeys) {
            for (String q : queries.subList(0, Math.min(3, queries.size()))) jobs.addAll(searchAdzuna(q, "in", "India"));
        } else if (!hasKeys) {
            System.out.println("[JobSearch] Adzuna keys not set — skipping Adzuna. "
                + "Get free keys at https://developer.adzuna.com/ and set ADZUNA_APP_ID / ADZUNA_APP_KEY");
        }

        if (!"adzuna".equals(platform)) {
            // 2. LinkedIn — read server-side only (the user's browser never loads linkedin.com).
            //    Every query x several cities; each page holds up to ~60 postings, small companies included.
            String exp = linkedInExperienceCode(profile);
            outer:
            for (String q : queries.subList(0, Math.min(3, queries.size()))) {
                for (String city : cities) {
                    if (linkedInThrottled) break outer;
                    jobs.addAll(searchLinkedIn(q, city, exp));
                    pause(700 + java.util.concurrent.ThreadLocalRandom.current().nextInt(600));   // jittered: LinkedIn answers 429 to bursts
                }
            }

            // 3. Remote-friendly public APIs, every query
            for (String q : queries.subList(0, Math.min(3, queries.size()))) {
                jobs.addAll(searchRemotive(q));
                jobs.addAll(searchHimalayas(q));
            }
            String allKeywords = String.join(" ", queries);
            jobs.addAll(searchRemoteOk(allKeywords));
            jobs.addAll(searchWeWorkRemotely(allKeywords));
            jobs.addAll(searchJobicy(allKeywords));
            jobs.addAll(searchArbeitnow(allKeywords));
            jobs.addAll(hackerNews.search(queries.get(0), 8));   // "Ask HN: Who is hiring?"
        }

        return dedupe(jobs);
    }

    private volatile boolean linkedInThrottled = false;
    public boolean isLinkedInThrottled() { return linkedInThrottled; }

    private static void pause(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /**
     * Search queries built from the resume: every target role, then skill-based titles
     * ("Java Spring Boot Developer", "React Developer"). Generic tools (git, jira…) are ignored.
     */
    public List<String> buildQueries(UserProfile profile) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        List<String> roles = new ArrayList<>();
        if (profile.getTargetRoles() != null)
            for (String r : profile.getTargetRoles()) if (r != null && !r.isBlank()) roles.add(r.trim());

        // The skills this resume leans on most (by how often it uses them), generic tools excluded.
        List<String> p = ProfileFocus.primarySkills(profile, 6);   // e.g. Java, Spring Boot, Microservices, Kafka...

        // Order matters: only the first 3 queries go to LinkedIn. Lead with the strongest skill pair,
        // then the resume's own target role, then the next skill pair.
        if (p.size() >= 2) out.add(p.get(0) + " " + p.get(1) + " Developer");
        if (!roles.isEmpty()) out.add(roles.get(0));
        if (p.size() >= 3) out.add(p.get(0) + " " + p.get(2) + " Developer");
        for (int i = 1; i < roles.size(); i++) out.add(roles.get(i));
        if (!p.isEmpty()) out.add(p.get(0) + " Developer");
        if (out.isEmpty()) out.add("Software Developer");
        List<String> result = new ArrayList<>(out);
        // typed-in skills are searched too, right after the strongest query
        if (profile.getUserSkills() != null) {
            int at = 1;
            for (String s : profile.getUserSkills()) result.add(at++, s + " Developer");
        }
        return result;
    }

    /** Candidate's city first, then India-wide, then other big tech hubs. */
    public List<String> buildLocations(UserProfile profile) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        String city = profile.getLocation() == null || profile.getLocation().isBlank() ? "Bengaluru" : profile.getLocation().trim();
        out.add(city.toLowerCase().contains("india") ? city : city + ", India");
        out.add("India");
        for (String c : List.of("Hyderabad", "Pune", "Chennai")) {
            if (!city.toLowerCase().contains(c.toLowerCase())) out.add(c + ", India");
        }
        return new ArrayList<>(out);
    }

    /** LinkedIn experience filter: 1 intern, 2 entry, 3 associate, 4 mid-senior, 5 director. */
    private String linkedInExperienceCode(UserProfile profile) {
        String lvl = profile.getExperienceLevel() == null ? "" : profile.getExperienceLevel().toLowerCase();
        return switch (lvl) {
            case "fresher", "junior" -> "2,3";
            case "mid"               -> "3,4";
            case "senior"            -> "4,5";
            default                  -> "2,3,4";
        };
    }

    /** Remote jobs are only useful if they accept candidates in India: worldwide/anywhere/APAC/Asia or India listed. */
    private boolean openToIndia(List<String> locations) {
        if (locations == null || locations.isEmpty()) return true;      // no restriction listed
        for (String l : locations) {
            String s = l == null ? "" : l.toLowerCase();
            if (s.isBlank() || MatchService.remoteEligibleRegion(s)) return true;
        }
        return false;
    }

    /** Same job posted twice (or by two sources) is shown once. */
    public List<JobMatch> dedupe(List<JobMatch> in) {
        java.util.LinkedHashMap<String, JobMatch> seen = new java.util.LinkedHashMap<>();
        for (JobMatch j : in) {
            String key = (j.getTitle() + "|" + j.getCompany()).toLowerCase().replaceAll("[^a-z0-9|]", "");
            JobMatch prev = seen.get(key);
            // keep the copy that has the longer description
            if (prev == null || len(j.getJobDescription()) > len(prev.getJobDescription())) seen.put(key, j);
        }
        return new ArrayList<>(seen.values());
    }

    private static int len(String s) { return s == null ? 0 : s.length(); }

    private boolean titleMatchesRole(String title, String role) {
        // Whole-word match on skill/role words only: "developer"/"engineer" alone must not make a job relevant,
        // and "java" must not match "JavaScript".
        java.util.Set<String> generic = java.util.Set.of("developer", "engineer", "software", "senior", "junior",
            "lead", "the", "and", "for", "with", "intern", "associate", "full");
        java.util.Set<String> titleTokens = ProfileFocus.tokens(title);
        for (String w : ProfileFocus.tokens(role)) {
            if (w.length() > 2 && !generic.contains(w) && titleTokens.contains(w)) return true;
        }
        return false;
    }

    private static String shorten(String html) {
        String t = Jsoup.parse(html == null ? "" : html).text();
        return t.length() > 3000 ? t.substring(0, 3000) : t;
    }

    // ══════════════════════════════════════════════════════════════
    //  JOBICY (remote jobs) and ARBEITNOW (Germany / Europe): public JSON APIs
    // ══════════════════════════════════════════════════════════════
    private List<JobMatch> searchJobicy(String role) {
        List<JobMatch> jobs = new ArrayList<>();
        try {
            HttpRequest req = HttpRequest.newBuilder().uri(URI.create("https://jobicy.com/api/v2/remote-jobs?count=50&tag=java"))
                .header("User-Agent", USER_AGENT).timeout(Duration.ofSeconds(TIMEOUT_SEC)).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) return jobs;
            for (JsonNode n : mapper.readTree(resp.body()).path("jobs")) {
                String title = Jsoup.parse(n.path("jobTitle").asText("")).text();
                String geo = n.path("jobGeo").asText("");
                if (title.isBlank() || !titleMatchesRole(title, role) || !openToIndia(List.of(geo))) continue;
                jobs.add(remoteCard("jobicy", title, n.path("companyName").asText(""), "Remote — " + geo,
                    n.path("url").asText(""), shorten(n.path("jobDescription").asText("")), n.path("pubDate").asText("")));
            }
        } catch (Exception e) {
            System.err.println("[Jobicy] Failed: " + e.getMessage());
        }
        return jobs;
    }

    private List<JobMatch> searchArbeitnow(String role) {
        List<JobMatch> jobs = new ArrayList<>();
        try {
            HttpRequest req = HttpRequest.newBuilder().uri(URI.create("https://www.arbeitnow.com/api/job-board-api"))
                .header("User-Agent", USER_AGENT).timeout(Duration.ofSeconds(TIMEOUT_SEC)).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) return jobs;
            for (JsonNode n : mapper.readTree(resp.body()).path("data")) {
                if (jobs.size() >= MAX_PER_SOURCE) break;
                String title = n.path("title").asText("");
                if (title.isBlank() || !titleMatchesRole(title, role)) continue;
                long seconds = n.path("created_at").asLong(0);
                String where = n.path("location").asText("").replaceFirst("^[,\\s]+", "");
                jobs.add(remoteCard("arbeitnow", title, n.path("company_name").asText(""),
                    where.isBlank() ? "Germany" : where + " (Europe)", n.path("url").asText(""),
                    shorten(n.path("description").asText("")),
                    seconds > 0 ? Instant.ofEpochSecond(seconds).toString() : ""));
            }
        } catch (Exception e) {
            System.err.println("[Arbeitnow] Failed: " + e.getMessage());
        }
        return jobs;
    }

    private static JobMatch remoteCard(String source, String title, String company, String location,
                                       String url, String description, String posted) {
        JobMatch job = new JobMatch();
        job.setSource(source);
        job.setTitle(title);
        job.setCompany(company);
        job.setLocation(location);
        job.setApplyUrl(url);
        job.setJobDescription(description);
        job.setPostedDate(posted);
        job.setSalaryRange("Not disclosed");
        return job;
    }

    // ══════════════════════════════════════════════════════════════
    //  REMOTE OK  (public JSON API; its terms require linking back to the job URL, which we do)
    // ══════════════════════════════════════════════════════════════
    private List<JobMatch> searchRemoteOk(String role) {
        List<JobMatch> jobs = new ArrayList<>();
        try {
            HttpRequest req = HttpRequest.newBuilder().uri(URI.create("https://remoteok.com/api"))
                .header("User-Agent", USER_AGENT).timeout(Duration.ofSeconds(TIMEOUT_SEC)).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) return jobs;
            for (JsonNode n : mapper.readTree(resp.body())) {
                if (jobs.size() >= MAX_PER_SOURCE) break;
                String title = n.path("position").asText("");
                if (title.isBlank() || !titleMatchesRole(title, role)) continue;
                String loc = n.path("location").asText("");
                if (!openToIndia(List.of(loc))) continue;
                JobMatch job = new JobMatch();
                job.setSource("remoteok");
                job.setTitle(title);
                job.setCompany(n.path("company").asText(""));
                job.setLocation("Remote — " + (loc.isBlank() ? "Worldwide" : loc));
                job.setApplyUrl(n.path("url").asText(""));
                job.setJobDescription(shorten(n.path("description").asText("")));
                job.setPostedDate(n.path("date").asText(""));
                double mn = n.path("salary_min").asDouble(0), mx = n.path("salary_max").asDouble(0);
                job.setSalaryRange(mn > 0 && mx > 0 ? "USD " + Math.round(mn) + " – " + Math.round(mx) : "Not disclosed");
                jobs.add(job);
            }
            System.out.println("[RemoteOK] Got " + jobs.size() + " jobs");
        } catch (Exception e) {
            System.err.println("[RemoteOK] Failed: " + e.getMessage());
        }
        return jobs;
    }

    // ══════════════════════════════════════════════════════════════
    //  WE WORK REMOTELY  (public RSS feed)
    // ══════════════════════════════════════════════════════════════
    private List<JobMatch> searchWeWorkRemotely(String role) {
        List<JobMatch> jobs = new ArrayList<>();
        try {
            HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("https://weworkremotely.com/categories/remote-programming-jobs.rss"))
                .header("User-Agent", USER_AGENT).timeout(Duration.ofSeconds(TIMEOUT_SEC)).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) return jobs;
            Document xml = Jsoup.parse(resp.body(), "", org.jsoup.parser.Parser.xmlParser());
            for (Element item : xml.select("item")) {
                if (jobs.size() >= MAX_PER_SOURCE) break;
                String raw = item.selectFirst("title") == null ? "" : item.selectFirst("title").text();
                String company = raw.contains(":") ? raw.substring(0, raw.indexOf(':')).trim() : "";
                String title   = raw.contains(":") ? raw.substring(raw.indexOf(':') + 1).trim() : raw;
                if (title.isBlank() || !titleMatchesRole(title, role)) continue;
                String region = item.selectFirst("region") == null ? "" : item.selectFirst("region").text();
                if (!openToIndia(List.of(region))) continue;
                JobMatch job = new JobMatch();
                job.setSource("weworkremotely");
                job.setTitle(title);
                job.setCompany(company);
                job.setLocation("Remote — " + (region.isBlank() ? "Worldwide" : region));
                job.setApplyUrl(item.selectFirst("link") == null ? "" : item.selectFirst("link").text());
                job.setJobDescription(shorten(item.selectFirst("description") == null ? "" : item.selectFirst("description").text()));
                try {
                    job.setPostedDate(java.time.ZonedDateTime.parse(item.selectFirst("pubDate").text(),
                        java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toString());
                } catch (Exception ignored) { job.setPostedDate(""); }
                job.setSalaryRange("Not disclosed");
                jobs.add(job);
            }
            System.out.println("[WWR] Got " + jobs.size() + " jobs");
        } catch (Exception e) {
            System.err.println("[WWR] Failed: " + e.getMessage());
        }
        return jobs;
    }

    // ══════════════════════════════════════════════════════════════
    //  HIMALAYAS  (public API, anonymous, remote jobs)
    // ══════════════════════════════════════════════════════════════
    private List<JobMatch> searchHimalayas(String role) {
        List<JobMatch> jobs = new ArrayList<>();
        try {
            String url = "https://himalayas.app/jobs/api/search?q=" + URLEncoder.encode(role, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder().uri(URI.create(url))
                .header("User-Agent", USER_AGENT).timeout(Duration.ofSeconds(TIMEOUT_SEC)).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) return jobs;
            for (JsonNode n : mapper.readTree(resp.body()).path("jobs")) {
                if (jobs.size() >= MAX_PER_SOURCE) break;
                JobMatch job = new JobMatch();
                job.setSource("himalayas");
                job.setTitle(n.path("title").asText(""));
                job.setCompany(n.path("companyName").asText(""));
                List<String> locs = new ArrayList<>();
                n.path("locationRestrictions").forEach(l -> locs.add(l.asText()));
                job.setLocation("Remote — " + (locs.isEmpty() ? "Worldwide" : String.join(", ", locs.subList(0, Math.min(3, locs.size())))
                    + (locs.size() > 3 ? " +" + (locs.size() - 3) : "")));
                job.setApplyUrl(n.path("applicationLink").asText(n.path("guid").asText("")));
                String desc = Jsoup.parse(n.path("description").asText(n.path("excerpt").asText(""))).text();
                job.setJobDescription(desc.length() > 3000 ? desc.substring(0, 3000) : desc);
                long ts = n.path("pubDate").asLong(0);
                job.setPostedDate(ts > 0 ? java.time.Instant.ofEpochSecond(ts).toString() : "");
                double mn = n.path("minSalary").asDouble(0), mx = n.path("maxSalary").asDouble(0);
                job.setSalaryRange(mn > 0 && mx > 0 ? n.path("currency").asText("") + " " + Math.round(mn) + " – " + Math.round(mx) : "Not disclosed");
                if (titleMatchesRole(job.getTitle(), role) && openToIndia(locs)) jobs.add(job);
            }
            System.out.println("[Himalayas] Got " + jobs.size() + " jobs");
        } catch (Exception e) {
            System.err.println("[Himalayas] Failed: " + e.getMessage());
        }
        return jobs;
    }

    // ══════════════════════════════════════════════════════════════
    //  REMOTIVE  (official public API, remote jobs)
    // ══════════════════════════════════════════════════════════════
    private List<JobMatch> searchRemotive(String role) {
        List<JobMatch> jobs = new ArrayList<>();
        try {
            String url = "https://remotive.com/api/remote-jobs?limit=" + MAX_PER_SOURCE
                + "&search=" + URLEncoder.encode(role, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder().uri(URI.create(url))
                .header("User-Agent", USER_AGENT).timeout(Duration.ofSeconds(TIMEOUT_SEC)).GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) return jobs;
            for (JsonNode n : mapper.readTree(resp.body()).path("jobs")) {
                JobMatch job = new JobMatch();
                job.setSource("remotive");
                job.setTitle(n.path("title").asText(""));
                job.setCompany(n.path("company_name").asText(""));
                job.setLocation("Remote — " + n.path("candidate_required_location").asText("Worldwide"));
                job.setApplyUrl(n.path("url").asText(""));
                String desc = Jsoup.parse(n.path("description").asText("")).text();
                job.setJobDescription(desc.length() > 3000 ? desc.substring(0, 3000) : desc);
                job.setPostedDate(n.path("publication_date").asText("") + (n.path("publication_date").asText("").length() == 19 ? "Z" : ""));
                String sal = n.path("salary").asText("");
                job.setSalaryRange(sal.isBlank() ? "Not disclosed" : sal);
                // Remotive's search is loose: keep only titles sharing a meaningful word with the target role
                if (titleMatchesRole(job.getTitle(), role) && openToIndia(List.of(n.path("candidate_required_location").asText("")))) jobs.add(job);
            }
            System.out.println("[Remotive] Got " + jobs.size() + " jobs");
        } catch (Exception e) {
            System.err.println("[Remotive] Failed: " + e.getMessage());
        }
        return jobs;
    }

    // ══════════════════════════════════════════════════════════════
    //  ADZUNA API  (aggregates Naukri, Indeed, and 50+ job boards)
    // ══════════════════════════════════════════════════════════════
    public List<JobMatch> searchAdzuna(String role, String countryCode, String countryLabel) {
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
                        String cur = "in".equals(countryCode) ? "₹" : ("au".equals(countryCode) ? "A$" : "$");
                        job.setSalaryRange(cur + Math.round(salMin) + " – " + cur + Math.round(salMax));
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
    private record CachedJobs(long at, List<JobMatch> jobs) {}
    private final java.util.concurrent.ConcurrentHashMap<String, CachedJobs> liCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, String> descCache = new java.util.concurrent.ConcurrentHashMap<>();

    @Value("${linkedin.cache-seconds:30}")
    private long liCacheSeconds;

    /** Only LinkedIn jobs posted within this many seconds (default 24h). Set LINKEDIN_MAX_AGE_SECONDS=3600 for the last hour. */
    @Value("${linkedin.max-age-seconds:86400}")
    private long liMaxAgeSeconds;

    /** Description already fetched earlier in this run of the app, or null. */
    public String cachedDescription(String url) { return url == null ? null : descCache.get(url); }

    /**
     * Cached wrapper: a (query, place) pair is re-fetched at most every few minutes, which keeps us under
     * LinkedIn's rate limit. If LinkedIn throttles a request, slightly older results are served instead of nothing.
     */
    private List<JobMatch> searchLinkedIn(String role, String location, String expCode) {
        String key = role + "|" + location + "|" + expCode;
        CachedJobs c = liCache.get(key);
        if (c != null && System.currentTimeMillis() - c.at() < liCacheSeconds * 1000L) return JobMatch.copies(c.jobs());
        List<JobMatch> fresh = fetchLinkedIn(role, location, expCode);
        if (!fresh.isEmpty()) {
            liCache.put(key, new CachedJobs(System.currentTimeMillis(), fresh));
            return JobMatch.copies(fresh);
        }
        // throttled: serve older results only while they are still recent, never stale (possibly closed) ones
        boolean usable = c != null && System.currentTimeMillis() - c.at() < liStaleMaxSeconds * 1000L;
        if (c != null && !usable) liCache.remove(key);
        return usable ? JobMatch.copies(c.jobs()) : fresh;
    }

    @Value("${linkedin.stale-max-seconds:600}")
    private long liStaleMaxSeconds;

    private final java.util.Set<String> closedUrls = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** True when a page fetched earlier showed the posting as closed / removed. */
    public boolean isClosed(String url) { return url != null && closedUrls.contains(url); }

    private static final String[] CLOSED_MARKERS = {
        "no longer accepting applications", "closed-job", "this job is no longer available",
        "job is no longer available", "this position has been filled", "position is no longer open",
        "job has expired", "this job has expired", "posting has expired"
    };

    private List<JobMatch> fetchLinkedIn(String role, String location, String expCode) {
        List<JobMatch> jobs = new ArrayList<>();
        try {
            String encodedRole = URLEncoder.encode(role, StandardCharsets.UTF_8);
            String encodedLoc  = URLEncoder.encode(location, StandardCharsets.UTF_8);
            // f_E = experience level | f_TPR=r<seconds> = posted within that many seconds | sortBy=DD = newest first
            String url = "https://www.linkedin.com/jobs/search/?keywords=" + encodedRole
                + "&location=" + encodedLoc
                + "&f_E=" + URLEncoder.encode(expCode, StandardCharsets.UTF_8)
                + "&f_TPR=r" + liMaxAgeSeconds + "&sortBy=DD";

            Document doc = null;
            for (int attempt = 1; attempt <= 3; attempt++) {          // back off on 429 instead of giving up
                try {
                    doc = Jsoup.connect(url).userAgent(USER_AGENT).timeout(TIMEOUT_SEC * 1000).get();
                    break;
                } catch (org.jsoup.HttpStatusException he) {
                    if (he.getStatusCode() != 429 || attempt == 3) throw he;
                    pause(2500L * attempt);
                }
            }
            if (doc == null) return jobs;

            Elements cards = doc.select("div.base-card");
            if (cards.isEmpty()) cards = doc.select("li.result-card");

            for (Element card : cards) {
                if (jobs.size() >= LINKEDIN_MAX) break;      // one page holds ~60 postings
                try {
                    JobMatch job = parseLinkedInCard(card, location);
                    if (job != null) jobs.add(job);
                } catch (Exception ignored) {}
            }
            System.out.println("[LinkedIn] Got " + jobs.size() + " jobs for: " + role + " @ " + location);
        } catch (org.jsoup.HttpStatusException e) {
            if (e.getStatusCode() == 429) linkedInThrottled = true;   // stop hammering; keep what we have
            System.err.println("[LinkedIn] HTTP " + e.getStatusCode() + " for " + role + " @ " + location);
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
        String cached = cachedDescription(url);
        if (cached != null) return cached;
        String text = fetchJobDescriptionRaw(url);
        if (looksLikeRealDescription(text)) {
            if (descCache.size() > 3000) descCache.clear();
            descCache.put(url, text);
            return text;
        }
        return "";       // login wall / error page / too short: never use it for scoring
    }

    private static boolean looksLikeRealDescription(String t) {
        if (t == null || t.length() < 150) return false;
        String s = t.toLowerCase();
        boolean wall = s.contains("sign in to view") || s.contains("join linkedin") || s.contains("authwall")
            || s.contains("verify you are human") || s.contains("access denied") || s.contains("too many requests");
        return !(wall && t.length() < 800);
    }

    private String fetchJobDescriptionRaw(String url) {
        try {
            Document doc = Jsoup.connect(url)
                .userAgent(USER_AGENT)
                .timeout(TIMEOUT_SEC * 1000)
                .get();

            // closed/expired postings: remember them so they are dropped from the results
            String head = (doc.select("[class*=closed-job], .top-card-layout__cta-container, .apply-button, title").outerHtml()
                + " " + doc.select("main, article").text()).toLowerCase();
            for (String m : CLOSED_MARKERS)
                if (head.contains(m)) { if (closedUrls.size() > 5000) closedUrls.clear(); closedUrls.add(url); return ""; }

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
        } catch (org.jsoup.HttpStatusException e) {
            if (e.getStatusCode() == 404 || e.getStatusCode() == 410) closedUrls.add(url);   // removed posting
            return "";
        } catch (Exception e) {
            return "";
        }
    }


    // ══════════════════════════════════════════════════════════════
    //  TARGETED COMPANY SEARCH (services / GCC / analytics firms hire through their own portals)
    // ══════════════════════════════════════════════════════════════
    private static final List<String> SERVICES_COMPANIES = List.of("Cognizant", "TCS", "Infosys", "Wipro", "HCLTech",
        "Capgemini", "Accenture", "LTIMindtree", "Tech Mahindra", "EPAM", "Nagarro", "Persistent Systems", "Mphasis",
        "Hexaware", "Coforge", "Virtusa", "Mastek", "Publicis Sapient");
    private static final List<String> GCC_COMPANIES = List.of("JPMorgan", "Goldman Sachs", "Wells Fargo", "Barclays",
        "Walmart Global Tech", "Target", "American Express", "Mastercard", "Visa", "Optum", "Citi", "HSBC", "UBS",
        "Deutsche Bank", "Fidelity", "Bosch", "Lowe's", "Morgan Stanley", "Standard Chartered", "Capital One");
    private static final List<String> ANALYTICS_COMPANIES = List.of("LatentView", "Tredence", "Fractal", "Mu Sigma",
        "ThoughtWorks", "Genpact", "EXL", "WNS", "Tiger Analytics", "Course5", "Sigmoid", "Quantiphi");

    /** focus = services | gcc | analytics | all | comma-separated company names. Returns only that company's postings. */
    public List<JobMatch> searchCompanies(UserProfile profile, String focus) {
        List<String> targets = new ArrayList<>();
        for (String f : focus.split(",")) {
            String k = f.trim();
            if (k.isEmpty()) continue;
            switch (k.toLowerCase()) {
                case "services" -> targets.addAll(SERVICES_COMPANIES);
                case "gcc" -> targets.addAll(GCC_COMPANIES);
                case "analytics" -> targets.addAll(ANALYTICS_COMPANIES);
                case "all" -> { targets.addAll(SERVICES_COMPANIES); targets.addAll(GCC_COMPANIES); targets.addAll(ANALYTICS_COMPANIES); }
                default -> targets.add(k);
            }
        }
        List<String> queries = buildQueries(profile);
        String role = queries.isEmpty() ? "Java Developer" : queries.get(0);
        String exp = linkedInExperienceCode(profile);
        List<JobMatch> out = new ArrayList<>();
        for (String company : new java.util.LinkedHashSet<>(targets)) {
            if (linkedInThrottled) break;
            String token = company.toLowerCase().replaceAll("[^a-z0-9]", "");
            for (JobMatch j : searchLinkedIn(role + " " + company, "India", exp)) {
                String c = j.getCompany() == null ? "" : j.getCompany().toLowerCase().replaceAll("[^a-z0-9]", "");
                if (!token.isEmpty() && c.contains(token)) out.add(j);
            }
            pause(900 + java.util.concurrent.ThreadLocalRandom.current().nextInt(700));
        }
        System.out.println("[JobSearch] company focus '" + focus + "': " + out.size() + " postings");
        return out;
    }
    private String buildRoleQuery(UserProfile profile) {
        List<String> roles = profile.getTargetRoles();
        if (roles != null && !roles.isEmpty()) return roles.get(0);
        return "Full Stack Developer";
    }
}