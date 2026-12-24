package AI_Driven.Resume.Analyzer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsoup.Jsoup;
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

/** Jooble API (https://jooble.org/api/about). Needs JOOBLE_API_KEY. Links go through Jooble. */
@Component
public class JoobleJobProvider implements JobProvider {

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

    @Value("${jooble.api-key:}") private String apiKey;
    @Value("${sync.jooble.min-interval-minutes:240}") private long minIntervalMinutes;

    @Override public String name() { return "jooble"; }
    @Override public boolean enabled() { return apiKey != null && !apiKey.isBlank(); }
    @Override public int priority() { return 0; }
    @Override public Duration minInterval() { return Duration.ofMinutes(minIntervalMinutes); }

    @Override
    public List<JobMatch> fetch(List<String> queries) throws Exception {
        List<JobMatch> out = new ArrayList<>();
        for (String q : queries) {
            String body = mapper.writeValueAsString(java.util.Map.of("keywords", q, "location", "India", "page", "1"));
            HttpRequest req = HttpRequest.newBuilder(
                    URI.create("https://jooble.org/api/" + URLEncoder.encode(apiKey, StandardCharsets.UTF_8)))
                .timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() == 429) throw new RateLimitedException("Jooble HTTP 429", Duration.ofHours(1));
            if (r.statusCode() != 200) throw new IllegalStateException("Jooble HTTP " + r.statusCode());
            out.addAll(parse(mapper.readTree(r.body())));
        }
        return out;
    }

    /** Maps a Jooble response body to postings (package-private for tests). */
    List<JobMatch> parse(JsonNode root) {
        List<JobMatch> out = new ArrayList<>();
        for (JsonNode n : root.path("jobs")) {
            String title = Jsoup.parse(n.path("title").asText("")).text();
            if (title.isBlank()) continue;
            JobMatch j = new JobMatch();
            j.setSource("jooble");
            j.setTitle(title);
            j.setCompany(n.path("company").asText(""));
            j.setLocation(n.path("location").asText("India"));
            j.setApplyUrl(n.path("link").asText(""));
            j.setJobDescription(Jsoup.parse(n.path("snippet").asText("")).text());
            j.setPostedDate(n.path("updated").asText(""));
            j.setEmploymentType(n.path("type").asText(""));
            String sal = n.path("salary").asText("");
            j.setSalaryRange(sal.isBlank() ? "Not disclosed" : sal);
            out.add(j);
        }
        return out;
    }
}
