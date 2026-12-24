package AI_Driven.Resume.Analyzer;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Optional integrations. Slack works through an incoming webhook (no OAuth needed):
 * set SLACK_WEBHOOK_URL to https://hooks.slack.com/services/...
 */
@RestController
@RequestMapping("/api/v1/integrations")
public class IntegrationController {

    @Value("${integrations.slack.webhook-url:}")
    private String slackWebhook;

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    /** Tells the frontend which integrations are configured. */
    @GetMapping("/status")
    public Map<String, Boolean> status() {
        return Map.of("slack", isSlackConfigured());
    }

    /** Posts the top matches to the configured Slack channel. Body: list of JobMatch. */
    @PostMapping("/slack")
    public ResponseEntity<?> sendToSlack(@RequestBody List<JobMatch> jobs) throws Exception {
        if (!isSlackConfigured()) {
            return ResponseEntity.badRequest().body(
                "Slack is not configured. Set SLACK_WEBHOOK_URL (an incoming webhook URL) and restart.");
        }
        if (jobs == null || jobs.isEmpty()) {
            return ResponseEntity.badRequest().body("No jobs to send");
        }
        StringBuilder sb = new StringBuilder("*Top job matches from AI Resume Analyzer*\n");
        jobs.stream().limit(10).forEach(j -> sb
            .append("• *").append(clean(j.getTitle())).append("* — ").append(clean(j.getCompany()))
            .append(" (").append(j.getMatchScore()).append("%)")
            .append(isHttp(j.getApplyUrl()) ? " <" + j.getApplyUrl() + "|apply>" : "")
            .append("\n"));

        HttpRequest req = HttpRequest.newBuilder(URI.create(slackWebhook))
            .timeout(Duration.ofSeconds(15))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(Map.of("text", sb.toString()))))
            .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() / 100 != 2) {
            return ResponseEntity.status(502).body("Slack rejected the message: HTTP " + resp.statusCode());
        }
        return ResponseEntity.ok(Map.of("sent", Math.min(10, jobs.size())));
    }

    private boolean isSlackConfigured() {
        return slackWebhook != null && slackWebhook.startsWith("https://hooks.slack.com/");
    }

    private static boolean isHttp(String u) {
        return u != null && (u.startsWith("https://") || u.startsWith("http://"));
    }

    private static String clean(String s) {
        return s == null ? "" : s.replaceAll("[<>&*_~`]", "");
    }
}
