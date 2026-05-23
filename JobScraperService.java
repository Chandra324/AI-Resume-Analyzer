package AI_Driven.Resume.Analyzer;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.stereotype.Service;

/**
 * Fetches and cleans job description text from any job posting URL.
 * Works with LinkedIn, Naukri, Indeed, company career pages, etc.
 * Uses JSoup - no browser automation, no account risk.
 */
@Service
public class JobScraperService {

    private static final int TIMEOUT_MS = 10_000;

    /**
     * Fetches the job description text from a URL.
     * Returns the cleaned text, or throws if the URL is unreachable.
     */
    public String scrapeJobDescription(String url) {
        try {
            Document doc = Jsoup.connect(url)
                    .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                             + "AppleWebKit/537.36 (KHTML, like Gecko) "
                             + "Chrome/120.0.0.0 Safari/537.36")
                    .timeout(TIMEOUT_MS)
                    .get();

            // Try well-known job description CSS selectors first
            String text = trySelectors(doc,
                    ".job-description",           // LinkedIn
                    ".desc",                       // Naukri
                    "#jobDescriptionText",         // Indeed
                    "[data-automation='jobAdDetails']", // Seek
                    ".job-details",
                    ".description",
                    "article",
                    "main"
            );

            // Fallback: just grab all body text
            if (text == null || text.isBlank()) {
                text = doc.body().text();
            }

            // Trim to avoid hitting token limits (first 3000 chars is enough)
            return text.length() > 3000 ? text.substring(0, 3000) : text;

        } catch (Exception e) {
            throw new RuntimeException("Could not fetch job description from URL: " + url
                    + ". Error: " + e.getMessage());
        }
    }

    private String trySelectors(Document doc, String... selectors) {
        for (String selector : selectors) {
            String text = doc.select(selector).text();
            if (text != null && text.length() > 100) {
                return text;
            }
        }
        return null;
    }
}