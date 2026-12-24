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
    private static final Map<String, String> WORKDAY = new LinkedHashMap<>();    // tenant|instance|site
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

        GREENHOUSE.put("HackerRank", "hackerrank");    GREENHOUSE.put("Sigmoid", "sigmoid");
        GREENHOUSE.put("Turing", "turing");            GREENHOUSE.put("Druva", "druva");
        GREENHOUSE.put("SingleStore", "singlestore");  GREENHOUSE.put("Commvault", "commvault");
        GREENHOUSE.put("Yugabyte", "yugabyte");        GREENHOUSE.put("Starburst", "starburst");
        GREENHOUSE.put("Razorpay", "razorpaysoftwareprivatelimited");
        GREENHOUSE.put("Observe.AI", "observeai");     GREENHOUSE.put("DevRev", "devrev");
        GREENHOUSE.put("Neo4j", "neo4j");
        LEVER.put("Hevo Data", "hevodata");     LEVER.put("FamPay", "fampay");
        LEVER.put("Nium", "nium");              LEVER.put("CRED", "cred");
        ASHBY.put("Tekion", "tekion");          ASHBY.put("ServiceTitan", "servicetitan");
        ASHBY.put("Sophos", "sophos");          ASHBY.put("Airwallex", "airwallex");
        ASHBY.put("Atlan", "atlan");

        // MNCs, product companies, startups and middleware vendors; India or the other target countries
        GREENHOUSE.put("OKX", "okx");
        GREENHOUSE.put("Affirm", "affirm");
        GREENHOUSE.put("Celonis", "celonis");
        GREENHOUSE.put("Deliveroo", "deliveroo");
        GREENHOUSE.put("Intercom", "intercom");
        GREENHOUSE.put("Binance", "binance");
        GREENHOUSE.put("Lyft", "lyft");
        GREENHOUSE.put("Tailscale", "tailscale");
        GREENHOUSE.put("Anthropic", "anthropic");
        GREENHOUSE.put("Mercury", "mercury");
        GREENHOUSE.put("Robinhood", "robinhood");
        GREENHOUSE.put("Asana", "asana");
        GREENHOUSE.put("Bybit", "bybit");
        GREENHOUSE.put("Valtech", "valtech");
        GREENHOUSE.put("Adyen", "adyen");
        GREENHOUSE.put("Verkada", "verkada");
        GREENHOUSE.put("HelloFresh", "hellofresh");
        GREENHOUSE.put("Faire", "faire");
        GREENHOUSE.put("Ripple", "ripple");
        GREENHOUSE.put("Pinterest", "pinterest");
        GREENHOUSE.put("Reddit", "reddit");
        GREENHOUSE.put("Instacart", "instacart");
        GREENHOUSE.put("Payoneer", "payoneer");
        GREENHOUSE.put("Monzo", "monzo");
        GREENHOUSE.put("CircleCI", "circleci");
        GREENHOUSE.put("Scale AI", "scaleai");
        GREENHOUSE.put("Ping Identity", "pingidentity");
        GREENHOUSE.put("Honeycomb", "honeycomb");
        GREENHOUSE.put("Contentful", "contentful");
        GREENHOUSE.put("Tamara", "tamara");
        GREENHOUSE.put("Culture Amp", "cultureamp");
        ASHBY.put("Xero", "xero");
        ASHBY.put("Thoughtworks", "thoughtworks");
        ASHBY.put("Kong", "kong");
        ASHBY.put("Cohere", "cohere");
        ASHBY.put("Lightspeed", "lightspeedhq");
        ASHBY.put("GetYourGuide", "getyourguide");
        ASHBY.put("Render", "render");
        ASHBY.put("Wealthsimple", "wealthsimple");
        ASHBY.put("Perplexity", "perplexity");
        ASHBY.put("Nubank", "nubank");
        ASHBY.put("Snyk", "snyk");
        ASHBY.put("Cribl", "cribl");
        ASHBY.put("ClickUp", "clickup");
        ASHBY.put("Camunda", "camunda");
        ASHBY.put("Mollie", "mollie");
        ASHBY.put("Mural", "mural");
        LEVER.put("SonarSource", "sonarsource");
        LEVER.put("MoonPay", "moonpay");
        SMART.put("Grab", "grab");
        SMART.put("Jitterbit", "jitterbit");
        SMART.put("SEEK", "seek");
        SMART.put("Canva", "canva");
        SMART.put("Endava", "endava");
        WORKDAY.put("Salesforce (MuleSoft)", "salesforce|12|External_Career_Site");
        WORKDAY.put("PayPal", "paypal|1|jobs");
        WORKDAY.put("PwC", "pwc|3|Global_Experienced_Careers");
        WORKDAY.put("S&P Global", "spgi|5|SPGI_Careers");
        WORKDAY.put("Motorola Solutions", "motorolasolutions|5|Careers");

        // SmartRecruiters company identifiers (checked: have India postings)
        SMART.put("Bosch", "BoschGroup");       SMART.put("ServiceNow", "ServiceNow");
        SMART.put("Experian", "Experian");      SMART.put("Wise", "Wise");
        SMART.put("Freshworks", "Freshworks");  SMART.put("Continental", "Continental");
        SMART.put("Ubisoft", "Ubisoft2");       SMART.put("Western Digital", "WesternDigital");
        // Workable account names (checked: have India jobs)
        WORKABLE.put("Apna", "apna");
        // Recruitee subdomains: none verified with India jobs yet; add via BOARDS_RECRUITEE
    }

    /** Countries whose openings are kept: name, ISO code (SmartRecruiters), words that identify them in a location. */
    private static final String[][] COUNTRIES = {
        {"India", "in", "india|bengaluru|bangalore|hyderabad|pune|mumbai|gurgaon|gurugram|chennai|noida|delhi|kolkata|ahmedabad"},
        {"Singapore", "sg", "singapore"},
        {"United Arab Emirates", "ae", "united arab emirates|uae|dubai|abu dhabi"},
        {"Germany", "de", "germany|berlin|munich|hamburg|frankfurt|cologne"},
        {"Netherlands", "nl", "netherlands|amsterdam|utrecht|rotterdam"},
        {"Ireland", "ie", "ireland|dublin(?!,? *(?:ca\\b|oh\\b|ohio|california))"},
        {"United Kingdom", "gb", "united kingdom|london(?!,? *(?:on\\b|ontario))|manchester|edinburgh"},
        {"Australia", "au", "australia|sydney|melbourne|brisbane"},
        {"Canada", "ca", "canada|toronto|vancouver|montreal"},
    };

    private volatile Pattern wanted;
    private volatile List<String[]> active;

    /** The configured countries (jobs.countries); all of the above by default. */
    private List<String[]> countries() {
        if (active == null) {
            Set<String> names = new HashSet<>();
            for (String n : (countryList == null ? "" : countryList).split(",")) if (!n.isBlank()) names.add(n.trim().toLowerCase(Locale.ROOT));
            List<String[]> picked = Arrays.stream(COUNTRIES)
                .filter(c -> names.isEmpty() || names.contains(c[0].toLowerCase(Locale.ROOT))).toList();
            active = picked.isEmpty() ? Collections.singletonList(COUNTRIES[0]) : picked;
        }
        return active;
    }

    boolean inTargetCountry(String location) {
        if (wanted == null) {
            StringJoiner words = new StringJoiner("|", "\\b(?:", ")\\b");
            for (String[] c : countries()) words.add(c[2]);
            wanted = Pattern.compile(words.toString(), Pattern.CASE_INSENSITIVE);
        }
        return location != null && wanted.matcher(location).find();
    }
    private static final Pattern TECH_TITLE = Pattern.compile(
        "developer|engineer|sde|programmer|software|backend|back-end|full.?stack|frontend|front-end", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOISE = Pattern.compile(
        "sales|support|solutions|customer|recruit|marketing|finance|legal|designer|data scientist|account|success|"
        + "security analyst|field|sdr|partner|counsel|people|talent|manager|director|vp\\b|head of|intern\\b", Pattern.CASE_INSENSITIVE);

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL).build();

    @org.springframework.beans.factory.annotation.Value("${jobs.countries:}") private String countryList;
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
        WORKDAY.forEach((name, site) -> tasks.add(new Named(name, () -> workday(name, site))));
        tasks.add(new Named("Amazon", () -> amazon()));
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
            catch (Exception e) { System.err.println("[Boards] " + t.company() + ": " + e); }
        });
        ok.removeAll(truncated);
        covered = Set.copyOf(ok);
        System.out.println("[Boards] " + all.size() + " tech jobs from " + tasks.size() + " company boards");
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

    // ── SmartRecruiters (postings in the target countries; details fetched only for relevant titles) ──
    private List<JobMatch> smartRecruiters(String company, String id) throws Exception {
        List<JobMatch> out = new ArrayList<>();
        int detailBudget = 40;
        for (String[] target : countries())
        for (int offset = 0; offset < 400; offset += 100) {
            JsonNode page = get("https://api.smartrecruiters.com/v1/companies/" + id
                + "/postings?country=" + target[1] + "&limit=100&offset=" + offset);
            JsonNode items = page.path("content");
            if (!items.isArray() || items.isEmpty()) break;
            for (JsonNode n : items) {
                String title = n.path("name").asText("");
                JsonNode l = n.path("location");
                String city = l.path("city").asText("");
                String loc = city.isBlank() ? target[0] : city + ", " + target[0];   // query is already by country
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
            String code = n.path("country_code").asText("");
            boolean here = countries().stream().anyMatch(c -> c[1].equalsIgnoreCase(code)) || inTargetCountry(loc);
            if (!here || !TECH_TITLE.matcher(title).find() || NOISE.matcher(title).find()) continue;
            out.add(make(company, "career-portal", title, loc, n.path("careers_url").asText(""),
                text(n.path("description").asText("") + " " + n.path("requirements").asText("")),
                n.path("created_at").asText("")));
        }
        return out;
    }

    // ── Workday (the JSON API behind a company's own careers page) ──
    private List<JobMatch> workday(String company, String spec) throws Exception {
        String[] p = spec.split("\\|");
        String host = "https://" + p[0] + ".wd" + p[1] + ".myworkdayjobs.com";
        String api = host + "/wday/cxs/" + p[0] + "/" + p[2];
        truncated.add(company);              // only a keyword search, so a missing job is not proof it closed
        Map<String, JsonNode> found = new LinkedHashMap<>();
        for (String query : new String[]{"Java India", "Java"}) {
            for (int offset = 0; offset < 60; offset += 20) {
                String body = "{\"appliedFacets\":{},\"limit\":20,\"offset\":" + offset
                    + ",\"searchText\":\"" + query + "\"}";
                JsonNode items = patiently(() -> post(api + "/jobs", body)).path("jobPostings");
                for (JsonNode n : items) found.putIfAbsent(n.path("externalPath").asText(""), n);
                if (items.size() < 20) break;
            }
        }
        List<JobMatch> out = new ArrayList<>();
        int detailBudget = 40, noDetail = 0;
        for (Map.Entry<String, JsonNode> e : found.entrySet()) {
            String path = e.getKey();
            String title = e.getValue().path("title").asText("");
            // the path names the main location even when the list only says "2 Locations"
            String where = e.getValue().path("locationsText").asText("");
            String fromPath = path.replaceFirst("^/job/([^/]*)/.*$", "$1").replace('-', ' ');
            if (!keep(title, where + " " + fromPath) || detailBudget-- <= 0) continue;
            try {
                Thread.sleep(300);           // Workday refuses bursts
                JsonNode d = patiently(() -> get(api + path)).path("jobPostingInfo");
                String loc = d.path("location").asText(where);
                if (!inTargetCountry(loc)) loc = loc + ", " + d.path("country").path("descriptor").asText("");
                out.add(make(company, "career-portal", title, loc,
                    d.path("externalUrl").asText(host + "/" + p[2] + path),
                    text(d.path("jobDescription").asText("")), d.path("startDate").asText("")));
            } catch (Exception failed) {     // still a real opening: list it with what the search returned
                noDetail++;
                out.add(make(company, "career-portal", title, fromPath, host + "/" + p[2] + path, "", ""));
            }
        }
        if (noDetail > 0) System.err.println("[Boards] " + company + ": " + noDetail + " jobs listed without a description");
        return out;
    }

    @FunctionalInterface
    private interface Call { JsonNode run() throws Exception; }

    /** Retries a request the site refused for coming too fast (HTTP 429), waiting longer each time. */
    private static JsonNode patiently(Call call) throws Exception {
        for (int attempt = 1; ; attempt++) {
            try { return call.run(); }
            catch (IllegalStateException e) {
                if (attempt == 4 || e.getMessage() == null || !e.getMessage().endsWith("HTTP 429")) throw e;
                Thread.sleep(3000L * attempt);
            }
        }
    }

    // ── Amazon (the JSON behind amazon.jobs) ──
    private List<JobMatch> amazon() throws Exception {
        truncated.add("Amazon");
        List<JobMatch> out = new ArrayList<>();
        for (String[] c : countries()) {
            JsonNode jobs = get("https://www.amazon.jobs/en/search.json?base_query=java&sort=recent&result_limit=50&loc_query="
                + java.net.URLEncoder.encode(c[0], java.nio.charset.StandardCharsets.UTF_8)).path("jobs");
            for (JsonNode n : jobs) {
                String title = n.path("title").asText("");
                String loc = n.path("normalized_location").asText(n.path("location").asText("")) + ", " + c[0];
                // loc_query is a loose match, so check the job's own location before adding the country
                if (!keep(title, n.path("normalized_location").asText("") + " " + n.path("location").asText(""))) continue;
                out.add(make("Amazon", "career-portal", title, loc, "https://www.amazon.jobs" + n.path("job_path").asText(""),
                    text(n.path("description").asText("") + " " + n.path("basic_qualifications").asText("")),
                    longDate(n.path("posted_date").asText(""))));
            }
        }
        return out;
    }

    /** "December 1, 2026" to an ISO instant; empty when it is something else. */
    static String longDate(String s) {
        try {
            return java.time.LocalDate.parse(s.replaceAll(" +", " ").trim(),
                java.time.format.DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH))
                .atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toString();
        } catch (Exception e) { return ""; }
    }

    private boolean keep(String title, String location) {
        return inTargetCountry(location) && TECH_TITLE.matcher(title).find() && !NOISE.matcher(title).find();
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
