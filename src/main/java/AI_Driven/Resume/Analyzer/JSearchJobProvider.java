package AI_Driven.Resume.Analyzer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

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
 * JSearch (RapidAPI) - Google-for-Jobs data with direct employer apply links where available.
 * Needs JSEARCH_API_KEY. The free tier is small, so the default interval is 12 hours.
 */
@Component
public class JSearchJobProvider implements JobProvider {

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

    @Value("${jsearch.api-key:}") private String apiKey;
    @Value("${jsearch.date-posted:week}") private String datePosted;
    @Value("${sync.jsearch.min-interval-minutes:720}") private long minIntervalMinutes;

    @Override public String name() { return "jsearch"; }
    @Override public boolean enabled() { return apiKey != null && !apiKey.isBlank(); }
    @Override public int priority() { return 2; }
    @Override public Duration minInterval() { return Duration.ofMinutes(minIntervalMinutes); }

    @Override
    public List<JobMatch> fetch(List<String> queries) throws Exception {
        List<JobMatch> out = new ArrayList<>();
        for (String q : queries) {
            String url = "https://jsearch.p.rapidapi.com/search?query="
                + URLEncoder.encode(q + " in India", StandardCharsets.UTF_8)
                + "&page=1&num_pages=1&country=in&date_posted=" + URLEncoder.encode(datePosted, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                .header("X-RapidAPI-Key", apiKey).header("X-RapidAPI-Host", "jsearch.p.rapidapi.com").GET().build();
            HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() == 429 || r.statusCode() == 403)   // 429 = rate limit, 403 = monthly quota exhausted
                throw new RateLimitedException("JSearch HTTP " + r.statusCode(), Duration.ofHours(6));
            if (r.statusCode() != 200) throw new IllegalStateException("JSearch HTTP " + r.statusCode());
            out.addAll(parse(mapper.readTree(r.body())));
        }
        return out;
    }

    /** Maps a JSearch response body to postings (package-private for tests). */
    List<JobMatch> parse(JsonNode root) {
        List<JobMatch> out = new ArrayList<>();
        for (JsonNode n : root.path("data")) {
            String title = n.path("job_title").asText("");
            if (title.isBlank()) continue;
            JobMatch j = new JobMatch();
            j.setSource("jsearch");
            j.setTitle(title);
            j.setCompany(n.path("employer_name").asText(""));
            StringBuilder loc = new StringBuilder();
            for (String f : new String[]{"job_city", "job_state", "job_country"}) {
                String v = n.path(f).asText("");
                if (!v.isBlank() && !"null".equals(v)) loc.append(loc.length() > 0 ? ", " : "").append(v);
            }
            boolean remote = n.path("job_is_remote").asBoolean(false);
            j.setLocation(loc.length() == 0 ? (remote ? "Remote" : "India") : loc.toString());
            if (remote) j.setWorkMode("REMOTE");
            // prefer a direct employer link over an aggregator one
            String link = n.path("job_apply_link").asText("");
            for (JsonNode o : n.path("apply_options"))
                if (o.path("is_direct").asBoolean(false) && !o.path("apply_link").asText("").isBlank()) {
                    link = o.path("apply_link").asText();
                    break;
                }
            j.setApplyUrl(link);
            String desc = n.path("job_description").asText("");
            j.setJobDescription(desc.length() > 3000 ? desc.substring(0, 3000) : desc);
            j.setPostedDate(n.path("job_posted_at_datetime_utc").asText(""));
            j.setEmploymentType(n.path("job_employment_type").asText(""));
            double min = n.path("job_min_salary").asDouble(0), max = n.path("job_max_salary").asDouble(0);
            j.setSalaryRange(min > 0 && max > 0
                ? n.path("job_salary_currency").asText("") + " " + Math.round(min) + " - " + Math.round(max)
                : "Not disclosed");
            int months = n.path("job_required_experience").path("required_experience_in_months").asInt(0);
            if (months >= 12) j.setMinYears(months / 12);
            out.add(j);
        }
        return out;
    }
}
