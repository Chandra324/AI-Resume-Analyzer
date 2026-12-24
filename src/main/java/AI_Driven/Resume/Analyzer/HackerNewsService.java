package AI_Driven.Resume.Analyzer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsoup.Jsoup;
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
import java.util.regex.Pattern;

/**
 * Social channel with a real public API: the monthly "Ask HN: Who is hiring?" thread (Algolia HN search,
 * anonymous). Facebook, Instagram and X are login-walled and are deliberately not scraped.
 */
@Service
public class HackerNewsService {

    private static final Pattern FRIENDLY = Pattern.compile("\\b(?:india|bengaluru|bangalore|worldwide|anywhere|global(?:ly)? remote|apac|asia)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOT_FOR_INDIA = Pattern.compile("\\b(us|usa|u\\.s\\.|united states|uk|eu|europe)[ -]*(only|based|residents)|must be located in the (us|uk|eu)|no remote", Pattern.CASE_INSENSITIVE);

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public List<JobMatch> search(String role, int max) {
        List<JobMatch> out = new ArrayList<>();
        try {
            JsonNode story = get("https://hn.algolia.com/api/v1/search_by_date?tags=story,author_whoishiring&query="
                + enc("Who is hiring") + "&hitsPerPage=3");
            String storyId = null;
            for (JsonNode h : story.path("hits")) {
                if (h.path("title").asText("").toLowerCase().contains("who is hiring")) { storyId = h.path("objectID").asText(); break; }
            }
            if (storyId == null) return out;

            String q = role.replaceAll("(?i)\\b(developer|engineer)\\b", "").trim();
            JsonNode res = get("https://hn.algolia.com/api/v1/search?tags=comment,story_" + storyId
                + "&query=" + enc(q.isBlank() ? role : q) + "&hitsPerPage=40");
            for (JsonNode h : res.path("hits")) {
                if (out.size() >= max) break;
                String html = h.path("comment_text").asText("");
                String plain = Jsoup.parse(html.replace("<p>", "\n")).wholeText().trim();
                if (plain.isBlank() || !FRIENDLY.matcher(plain).find() || NOT_FOR_INDIA.matcher(plain).find()) continue;
                String first = plain.split("\n")[0].trim();
                String[] parts = first.split("\\|");
                if (parts.length < 2) continue;   // real job posts follow "Company | Role | Location"
                JobMatch j = new JobMatch();
                j.setSource("hackernews");
                j.setCompany(parts[0].trim().length() > 60 ? "See post" : parts[0].trim());
                j.setTitle(parts.length > 1 ? parts[1].trim() : (first.length() > 100 ? first.substring(0, 100) : first));
                j.setLocation(parts.length > 2 ? parts[2].trim() : "See post");
                j.setApplyUrl("https://news.ycombinator.com/item?id=" + h.path("objectID").asText());
                j.setJobDescription(plain.length() > 3000 ? plain.substring(0, 3000) : plain);
                j.setPostedDate(Instant.ofEpochSecond(h.path("created_at_i").asLong(0)).toString());
                j.setSalaryRange("Not disclosed");
                out.add(j);
            }
            System.out.println("[HN] Got " + out.size() + " hiring posts");
        } catch (Exception e) {
            System.err.println("[HN] Failed: " + e.getMessage());
        }
        return out;
    }

    private JsonNode get(String url) throws Exception {
        HttpRequest r = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).GET().build();
        HttpResponse<String> resp = http.send(r, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) throw new IllegalStateException("HTTP " + resp.statusCode());
        return mapper.readTree(resp.body());
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
