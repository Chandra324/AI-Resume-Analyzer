package AI_Driven.Resume.Analyzer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Real company career-portal jobs from the public, anonymous job-board APIs of
 * Greenhouse, Lever and Ashby. No login, no credentials, no scraping of protected pages.
 *
 * The board lists below were checked to actually have India openings. Add more by token name.
 */
@Service
public class CompanyBoardService {

    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/124.0 Safari/537.36";
    /** Boards are re-fetched on (almost) every search; 0 disables the cache entirely. */
    @org.springframework.beans.factory.annotation.Value("${boards.cache-seconds:60}")
    private long cacheSeconds;

    // company display name -> board token
    private static final Map<String, String> GREENHOUSE = new LinkedHashMap<>();
    private static final Map<String, String> LEVER = new LinkedHashMap<>();
    private static final Map<String, String> ASHBY = new LinkedHashMap<>();
    private static final Map<String, String> SMART = new LinkedHashMap<>();
    private static final Map<String, String> WORKABLE = new LinkedHashMap<>();
    private static final Map<String, String> RECRUITEE = new LinkedHashMap<>();
    static {
        GREENHOUSE.put("Groww", "groww");       GREENHOUSE.put("Databricks", "databricks");
        GREENHOUSE.put("Stripe", "stripe");     GREENHOUSE.put("GitLab", "gitlab");
        GREENHOUSE.put("Elastic", "elastic");   GREENHOUSE.put("Twilio", "twilio");
        GREENHOUSE.put("Okta", "okta");         GREENHOUSE.put("Coinbase", "coinbase");
        GREENHOUSE.put("Airbnb", "airbnb");     GREENHOUSE.put("Zscaler", "zscaler");
        GREENHOUSE.put("MongoDB", "mongodb");
        GREENHOUSE.put("Pure Storage", "purestorage"); GREENHOUSE.put("Rubrik", "rubrik");
        GREENHOUSE.put("HighRadius", "highradius");    GREENHOUSE.put("Anaplan", "anaplan");
        GREENHOUSE.put("InMobi", "inmobi");            GREENHOUSE.put("Fivetran", "fivetran");
        GREENHOUSE.put("Smartsheet", "smartsheet");    GREENHOUSE.put("Toast", "toast");
        GREENHOUSE.put("Netskope", "netskope");        GREENHOUSE.put("Appian", "appian");
        GREENHOUSE.put("Agoda", "agoda");              GREENHOUSE.put("SolarWinds", "solarwinds");
        GREENHOUSE.put("Sumo Logic", "sumologic");     GREENHOUSE.put("Contentstack", "contentstack");
        GREENHOUSE.put("JFrog", "jfrog");              GREENHOUSE.put("Yext", "yext");
        GREENHOUSE.put("Zuora", "zuora");              GREENHOUSE.put("New Relic", "newrelic");
        GREENHOUSE.put("Bloomreach", "bloomreach");    GREENHOUSE.put("Datadog", "datadog");
        GREENHOUSE.put("Samsara", "samsara");          GREENHOUSE.put("Flexport", "flexport");
        GREENHOUSE.put("Mixpanel", "mixpanel");        GREENHOUSE.put("Fastly", "fastly");
        GREENHOUSE.put("Figma", "figma");
        LEVER.put("Meesho", "meesho");          LEVER.put("Paytm", "paytm");
        LEVER.put("JumpCloud", "jumpcloud");    LEVER.put("Mindtickle", "mindtickle");
        LEVER.put("Pocket FM", "pocketfm");     LEVER.put("Zeta", "zeta");
        ASHBY.put("Sarvam AI", "sarvam");       ASHBY.put("OpenAI", "openai");
        ASHBY.put("Notion", "notion");          ASHBY.put("ClickHouse", "clickhouse");
        ASHBY.put("Snowflake", "snowflake");    ASHBY.put("ElevenLabs", "elevenlabs");

        // SmartRecruiters company identifiers (checked: have India postings)
        SMART.put("Bosch", "BoschGroup");       SMART.put("ServiceNow", "ServiceNow");
        SMART.put("Experian", "Experian");      SMART.put("Wise", "Wise");
        SMART.put("Freshworks", "Freshworks");  SMART.put("Continental", "Continental");
        SMART.put("Ubisoft", "Ubisoft2");       SMART.put("Western Digital", "WesternDigital");
        // Workable account names (checked: have India jobs)
        WORKABLE.put("Apna", "apna");
        // Recruitee subdomains: none verified with India jobs yet; add via BOARDS_RECRUITEE
    }

    private static final Pattern INDIA = Pattern.compile(
        "\\b(?:india|bengaluru|bangalore|hyderabad|pune|mumbai|gurgaon|gurugram|chennai|noida|delhi|kolkata|ahmedabad)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern TECH_TITLE = Pattern.compile(
        "developer|engineer|sde|programmer|software|backend|back-end|full.?stack|frontend|front-end", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOISE = Pattern.compile(
        "sales|support|solutions|customer|recruit|marketing|finance|legal|designer|data scientist|account|success|"
        + "security analyst|field|sdr|partner|counsel|people|talent|manager|director|vp\\b|head of|intern\\b", Pattern.CASE_INSENSITIVE);

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL).build();

    @org.springframework.beans.factory.annotation.Value("${boards.extra.greenhouse:}") private String extraGreenhouse;
    @org.springframework.beans.factory.annotation.Value("${boards.extra.lever:}")      private String extraLever;
    @org.springframework.beans.factory.annotation.Value("${boards.extra.ashby:}")      private String extraAshby;

    @org.springframework.beans.factory.annotation.Value("${boards.extra.smartrecruiters:}") private String extraSmart;
    @org.springframework.beans.factory.annotation.Value("${boards.extra.workable:}")        private String extraWorkable;
    @org.springframework.beans.factory.annotation.Value("${boards.extra.recruitee:}")       private String extraRecruitee;

    private static List<String> split(String csv) {
        List<String> out = new ArrayList<>();
        if (csv != null) for (String s : csv.split(",")) if (s.trim().matches("[A-Za-z0-9_-]+")) out.add(s.trim());
        return out;
    }
    private static String pretty(String token) { return token.substring(0, 1).toUpperCase() + token.substring(1); }

    @FunctionalInterface
    private interface BoardTask { List<JobMatch> run() throws Exception; }
    private record Named(String company, BoardTask task) {}

    /** Companies whose board answered successfully in the last fetch (a job missing from them is really closed). */
    private volatile Set<String> covered = Set.of();
    /** Companies whose listing was cut off in this fetch: a job missing from them may still be open. */
    private final Set<String> truncated = ConcurrentHashMap.newKeySet();
    public Set<String> coveredCompanies() { return covered; }

    private volatile List<JobMatch> cache = List.of();
    private volatile long cachedAt = 0;

    /** India-based, technical openings from all configured boards (cached 15 min). */
    public synchronized List<JobMatch> fetchIndiaTechJobs() {
        if (System.currentTimeMillis() - cachedAt < cacheSeconds * 1000L && !cache.isEmpty()) return JobMatch.copies(cache);

        List<Named> tasks = new ArrayList<>();
        GREENHOUSE.forEach((name, token) -> tasks.add(new Named(name, () -> greenhouse(name, token))));
        LEVER.forEach((name, token) -> tasks.add(new Named(name, () -> lever(name, token))));
        ASHBY.forEach((name, token) -> tasks.add(new Named(name, () -> ashby(name, token))));
        SMART.forEach((name, token) -> tasks.add(new Named(name, () -> smartRecruiters(name, token))));
        WORKABLE.forEach((name, token) -> tasks.add(new Named(name, () -> workable(name, token))));
        RECRUITEE.forEach((name, token) -> tasks.add(new Named(name, () -> recruitee(name, token))));
        for (String t : split(extraSmart))     tasks.add(new Named(pretty(t), () -> smartRecruiters(pretty(t), t)));
        for (String t : split(extraWorkable))  tasks.add(new Named(pretty(t), () -> workable(pretty(t), t)));
        for (String t : split(extraRecruitee)) tasks.add(new Named(pretty(t), () -> recruitee(pretty(t), t)));
        // Extra boards from config, e.g. BOARDS_GREENHOUSE=acme,widgetco  (token = the name in the board URL)
        for (String t : split(extraGreenhouse)) tasks.add(new Named(pretty(t), () -> greenhouse(pretty(t), t)));
        for (String t : split(extraLever))      tasks.add(new Named(pretty(t), () -> lever(pretty(t), t)));
        for (String t : split(extraAshby))      tasks.add(new Named(pretty(t), () -> ashby(pretty(t), t)));

        List<JobMatch> all = Collections.synchronizedList(new ArrayList<>());
        Set<String> ok = ConcurrentHashMap.newKeySet();
        truncated.clear();
        tasks.parallelStream().forEach(t -> {
            try { all.addAll(t.task().run()); ok.add(t.company()); }
            catch (Exception e) { System.err.println("[Boards] " + e.getMessage()); }
        });
        ok.removeAll(truncated);
        covered = Set.copyOf(ok);
        System.out.println("[Boards] " + all.size() + " India tech jobs from " + tasks.size() + " company boards");
        cache = new ArrayList<>(all);
        cachedAt = System.currentTimeMillis();
        return JobMatch.copies(cache);
    }

    // ── Greenhouse ──
    private List<JobMatch> greenhouse(String company, String token) throws Exception {
        List<JobMatch> out = new ArrayList<>();
        JsonNode root = get("https://boards-api.greenhouse.io/v1/boards/" + token + "/jobs?content=true");
        for (JsonNode n : root.path("jobs")) {
            String title = n.path("title").asText("");
            String loc = n.path("location").path("name").asText("");
            if (!keep(title, loc)) continue;
            out.add(make(company, "career-portal", title, loc, n.path("absolute_url").asText(""),
                text(n.path("content").asText("")),
                n.path("first_published").asText(n.path("updated_at").asText(""))));   // updated_at changes on every edit
        }
        return out;
    }

    // ── Lever ──
    private List<JobMatch> lever(String company, String token) throws Exception {
        List<JobMatch> out = new ArrayList<>();
        JsonNode root = get("https://api.lever.co/v0/postings/" + token + "?mode=json");
        for (JsonNode n : root) {
            String title = n.path("text").asText("");
            String loc = n.path("categories").path("location").asText("");
            if (!keep(title, loc)) continue;
            long ms = n.path("createdAt").asLong(0);
            out.add(make(company, "career-portal", title, loc, n.path("hostedUrl").asText(""),
                n.path("descriptionPlain").asText(""), ms > 0 ? Instant.ofEpochMilli(ms).toString() : ""));
        }
        return out;
    }

    // ── Ashby ──
    private List<JobMatch> ashby(String company, String token) throws Exception {
        List<JobMatch> out = new ArrayList<>();
        JsonNode root = get("https://api.ashbyhq.com/posting-api/job-board/" + token);
        for (JsonNode n : root.path("jobs")) {
            String title = n.path("title").asText("");
            String loc = n.path("location").asText("");
            if (!keep(title, loc)) continue;
            out.add(make(company, "career-portal", title, loc, n.path("jobUrl").asText(""),
                n.path("descriptionPlain").asText(""), n.path("publishedAt").asText("")));
        }
        return out;
    }

    // ── SmartRecruiters (India postings; details fetched only for relevant titles) ──
    private List<JobMatch> smartRecruiters(String company, String id) throws Exception {
        List<JobMatch> out = new ArrayList<>();
        int detailBudget = 40;
        for (int offset = 0; offset < 400; offset += 100) {
            JsonNode page = get("https://api.smartrecruiters.com/v1/companies/" + id
                + "/postings?country=in&limit=100&offset=" + offset);
            JsonNode items = page.path("content");
            if (!items.isArray() || items.isEmpty()) break;
            for (JsonNode n : items) {
                String title = n.path("name").asText("");
                JsonNode l = n.path("location");
                String city = l.path("city").asText("");
                String loc = city.isBlank() ? "India" : city + ", India";   // query is already country=in
                if (!TECH_TITLE.matcher(title).find() || NOISE.matcher(title).find()) continue;
                String desc = "";
                if (detailBudget-- > 0) {
                    try {
                        JsonNode d = get("https://api.smartrecruiters.com/v1/companies/" + id + "/postings/" + n.path("id").asText());
                        StringBuilder sb = new StringBuilder();
                        for (String s : new String[]{"jobDescription", "qualifications", "additionalInformation"})
                            sb.append(' ').append(Jsoup.parse(d.path("jobAd").path("sections").path(s).path("text").asText("")).text());
                        desc = sb.toString().trim();
                    } catch (Exception ignored) { }
                }
                out.add(make(company, "career-portal", title, loc,
                    "https://jobs.smartrecruiters.com/" + id + "/" + n.path("id").asText(), desc,
                    n.path("releasedDate").asText("")));
            }
            if (items.size() < 100) break;
            if (offset + 100 >= 400) truncated.add(company);
        }
        return out;
    }

    // ── Workable (public v3 board API) ──
    private List<JobMatch> workable(String company, String account) throws Exception {
        List<JobMatch> out = new ArrayList<>();
        JsonNode root = post("https://apply.workable.com/api/v3/accounts/" + account + "/jobs",
            "{\"query\":\"\",\"location\":[],\"department\":[],\"worktype\":[],\"remote\":[]}");
        int detailBudget = 30;
        if (root.hasNonNull("nextPage") || root.path("total").asInt(0) > root.path("results").size()) truncated.add(company);
        for (JsonNode n : root.path("results")) {
            String title = n.path("title").asText("");
            String country = n.path("location").path("country").asText("");
            String city = n.path("location").path("city").asText("");
            String loc = (city.isBlank() ? "" : city + ", ") + country;
            if (!keep(title, loc.isBlank() ? "" : loc)) continue;
            String code = n.path("shortcode").asText("");
            String desc = "";
            if (detailBudget-- > 0) {
                try {
                    JsonNode d = get("https://apply.workable.com/api/v2/accounts/" + account + "/jobs/" + code);
                    desc = text(d.path("description").asText("") + " " + d.path("requirements").asText(""));
                } catch (Exception ignored) { }
            }
            out.add(make(company, "career-portal", title, loc,
                "https://apply.workable.com/" + account + "/j/" + code + "/", desc, n.path("published").asText("")));
        }
        return out;
    }

    // ── Recruitee (public offers API) ──
    private List<JobMatch> recruitee(String company, String sub) throws Exception {
        List<JobMatch> out = new ArrayList<>();
        JsonNode root = get("https://" + sub + ".recruitee.com/api/offers/");
        for (JsonNode n : root.path("offers")) {
            String title = n.path("title").asText("");
            String loc = n.path("location").asText(n.path("city").asText("") + " " + n.path("country").asText(""));
            boolean india = "IN".equalsIgnoreCase(n.path("country_code").asText("")) || INDIA.matcher(loc).find();
            if (!india || !TECH_TITLE.matcher(title).find() || NOISE.matcher(title).find()) continue;
            out.add(make(company, "career-portal", title, loc, n.path("careers_url").asText(""),
                text(n.path("description").asText("") + " " + n.path("requirements").asText("")),
                n.path("created_at").asText("")));
        }
        return out;
    }

    private boolean keep(String title, String location) {
        return INDIA.matcher(location).find() && TECH_TITLE.matcher(title).find() && !NOISE.matcher(title).find();
    }

    private JobMatch make(String company, String source, String title, String loc, String url, String desc, String posted) {
        JobMatch j = new JobMatch();
        j.setSource(source);
        j.setTitle(title);
        j.setCompany(company);
        j.setLocation(loc);
        j.setApplyUrl(url);
        j.setJobDescription(desc.length() > 3000 ? desc.substring(0, 3000) : desc);
        j.setPostedDate(posted);
        j.setSalaryRange("Not disclosed");
        return j;
    }

    private static String text(String escapedHtml) {
        // Greenhouse returns HTML-escaped HTML; unescape once, then strip tags.
        String once = Jsoup.parse(escapedHtml).text();
        return Jsoup.parse(once).text();
    }

    private JsonNode post(String url, String json) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(25))
            .header("User-Agent", UA).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json)).build();
        HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) throw new IllegalStateException(url + " -> HTTP " + r.statusCode());
        return mapper.readTree(r.body());
    }

    private JsonNode get(String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(25))
            .header("User-Agent", UA).GET().build();
        HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) throw new IllegalStateException(url + " -> HTTP " + r.statusCode());
        return mapper.readTree(r.body());
    }
}
