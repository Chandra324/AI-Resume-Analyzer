package AI_Driven.Resume.Analyzer;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds public "we are hiring" LinkedIn posts WITHOUT logging in to LinkedIn and without the user's browser
 * touching it: the server asks a public search engine for indexed linkedin.com/posts results and uses the
 * snippet text shown there. Results are best-effort (a search engine may rate-limit or change its page).
 */
@Service
public class HiringPostService {

    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
    private static final Pattern HIRING = Pattern.compile("hiring|looking for|vacanc|opening|walk-?in|join (our|us)|urgent requirement|requirement", Pattern.CASE_INSENSITIVE);
    private static final Pattern CITY = Pattern.compile("bengaluru|bangalore|hyderabad|pune|chennai|mumbai|delhi|gurgaon|gurugram|noida|kolkata|ahmedabad|remote|india", Pattern.CASE_INSENSITIVE);
    private static final long MAX_AGE_MS = 45L * 24 * 3600 * 1000;

    private volatile boolean throttled = false;
    private volatile String lastNote = "";

    /** Empty when the last run worked; otherwise a plain-language reason it returned little or nothing. */
    public String getLastNote() { return lastNote; }

    /** @param queries resume-derived role queries; @param city candidate's city */
    public List<JobMatch> search(List<String> queries, String city, int max) {
        List<JobMatch> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        throttled = false;
        lastNote = "";
        String c = (city == null || city.isBlank()) ? "India" : city;
        List<String> variants = new ArrayList<>();
        for (String q : queries.subList(0, Math.min(3, queries.size()))) {
            variants.add("site:linkedin.com/posts \"we are hiring\" " + q + " " + c);
            variants.add("site:linkedin.com/posts hiring " + q + " India");
        }
        for (String v : variants) {
            if (out.size() >= max || throttled) break;
            try {
                fetch(v, out, seen, max);
                Thread.sleep(900);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                System.err.println("[HiringPosts] " + e.getMessage());
                if (e instanceof org.jsoup.HttpStatusException h && (h.getStatusCode() == 403 || h.getStatusCode() == 429 || h.getStatusCode() == 202)) {
                    throttled = true;
                    lastNote = "the search engine refused automated requests (HTTP " + h.getStatusCode() + ")";
                }
            }
        }
        System.out.println("[HiringPosts] Got " + out.size() + " posts");
        return out;
    }

    private void fetch(String query, List<JobMatch> out, Set<String> seen, int max) throws Exception {
        Document doc = Jsoup.connect("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8))
            .userAgent(UA).timeout(15000).get();
        if (doc.html().contains("anomaly") || doc.select("div.result").isEmpty() && doc.html().toLowerCase().contains("captcha")) {
            throttled = true;
            lastNote = "the search engine is showing a bot check right now";
            return;
        }

        for (Element r : doc.select("div.result")) {
            if (out.size() >= max) break;
            Element a = r.selectFirst("a.result__a");
            if (a == null) continue;
            String url = decode(a.attr("href"));
            if (url == null || !url.contains("linkedin.com/posts/")) continue;
            String clean = url.contains("?") ? url.substring(0, url.indexOf('?')) : url;
            if (!seen.add(clean)) continue;

            Element sn = r.selectFirst(".result__snippet");
            String text = (sn != null ? sn.text() : a.text()).replaceAll("\\s+", " ").trim();
            if (text.isBlank() || !HIRING.matcher(text + " " + a.text()).find()) continue;

            long postedMs = postedMillis(clean);
            if (postedMs > 0 && System.currentTimeMillis() - postedMs > MAX_AGE_MS) continue;   // stale post

            Matcher cm = CITY.matcher(text);
            JobMatch j = new JobMatch();
            j.setSource("linkedin-post");
            j.setTitle(headline(text, a.text()));
            j.setCompany(posterName(clean));
            j.setLocation(cm.find() ? cm.group().substring(0, 1).toUpperCase() + cm.group().substring(1).toLowerCase() : "See post");
            j.setApplyUrl(clean);
            j.setJobDescription(text);
            j.setPostedDate(postedMs > 0 ? Instant.ofEpochMilli(postedMs).toString() : "");
            j.setSalaryRange("Not disclosed");
            out.add(j);
        }
    }

    /** DuckDuckGo wraps results as //duckduckgo.com/l/?uddg=<encoded target>. */
    private static String decode(String href) {
        try {
            int i = href.indexOf("uddg=");
            if (i < 0) return href.startsWith("http") ? href : null;
            String enc = href.substring(i + 5);
            int amp = enc.indexOf('&');
            if (amp > 0) enc = enc.substring(0, amp);
            return URLDecoder.decode(enc, StandardCharsets.UTF_8);
        } catch (Exception e) { return null; }
    }

    /** LinkedIn activity ids embed a timestamp: epoch millis = id >> 22. */
    private static long postedMillis(String url) {
        Matcher m = Pattern.compile("activity-(\\d{15,20})").matcher(url);
        if (!m.find()) return 0;
        try {
            long ms = Long.parseLong(m.group(1)) >> 22;
            return (ms > 1_300_000_000_000L && ms < 4_000_000_000_000L) ? ms : 0;
        } catch (Exception e) { return 0; }
    }

    private static String posterName(String url) {
        Matcher m = Pattern.compile("linkedin\\.com/posts/([^_/]+)_").matcher(url);
        if (!m.find()) return "LinkedIn post";
        String slug = m.group(1).replaceAll("-[a-z0-9]*\\d[a-z0-9]{5,}$", "");   // drop the trailing member id
        StringBuilder sb = new StringBuilder();
        for (String w : slug.split("-")) if (!w.isBlank()) sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)).append(' ');
        return "Post by " + sb.toString().trim();
    }

    private static String headline(String snippet, String fallback) {
        String s = snippet.replaceAll("[*_#]|\\p{So}|\\p{Cs}", " ").replaceAll("\\s+", " ").trim();
        Matcher m = Pattern.compile("(?i)(we are hiring|hiring|looking for|urgent requirement)[^.|]{0,90}").matcher(s);
        String h = m.find() ? m.group().trim() : (s.isBlank() ? fallback : s);
        return h.length() > 110 ? h.substring(0, 110) + "…" : h;
    }
}
