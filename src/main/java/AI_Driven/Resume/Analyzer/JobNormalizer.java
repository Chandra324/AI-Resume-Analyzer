package AI_Driven.Resume.Analyzer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.regex.Pattern;

/** Pure helpers that turn a provider's raw posting into the fields the store keeps. No I/O, no AI. */
final class JobNormalizer {

    private JobNormalizer() {}

    static String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest((s == null ? "" : s).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String alnum(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** "Hyderabad, Telangana, India" -> "hyderabad"; "Remote - Worldwide" -> "remote". */
    static String cityOf(String location) {
        if (location == null) return "";
        String first = location.toLowerCase(Locale.ROOT).split("[,\\u2014\\u2013/(|]|\\s-\\s")[0];
        return alnum(first);
    }

    /** The same opening listed twice (or by two providers) gets the same key: company + title + city. */
    static String dedupeKey(JobMatch j) {
        return sha256(alnum(j.getCompany()) + "|" + alnum(j.getTitle()) + "|" + cityOf(j.getLocation()));
    }

    /** Changes when anything that matters for matching changes. */
    static String contentHash(JobMatch j) {
        return sha256(String.join("\u0001",
            nz(j.getTitle()), nz(j.getCompany()), nz(j.getLocation()), nz(j.getApplyUrl()), nz(j.getJobDescription())));
    }

    private static String nz(String s) { return s == null ? "" : s.trim(); }

    /** Parses the date formats the providers use; null when unknown. */
    static Instant parseDate(String s) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        try { return Instant.parse(t); } catch (Exception ignored) {}
        try { return OffsetDateTime.parse(t).toInstant(); } catch (Exception ignored) {}
        try { return LocalDateTime.parse(t).toInstant(ZoneOffset.UTC); } catch (Exception ignored) {}
        try { return LocalDate.parse(t.length() >= 10 ? t.substring(0, 10) : t).atStartOfDay().toInstant(ZoneOffset.UTC); }
        catch (Exception ignored) {}
        try {
            long v = Long.parseLong(t);
            return Instant.ofEpochMilli(v < 10_000_000_000L ? v * 1000L : v);
        } catch (Exception ignored) {}
        return null;
    }

    private static final Pattern HYBRID = Pattern.compile(
        "\\bhybrid\\b(?![- ](?:cloud|app|mobile|infrastructure|environment|architecture|search|data))");
    private static final Pattern REMOTE_STRONG = Pattern.compile(
        "fully remote|100% remote|remote[- ]first|work from home|work-from-home|wfh|remote position|remote role|this is a remote|remote opportunity");
    private static final Pattern ONSITE = Pattern.compile(
        "\\bon[- ]?site\\b|work from office|in[- ]office|office[- ]based|work from the office");

    /** REMOTE / HYBRID / ONSITE / UNKNOWN. Honest about what the text says; UNKNOWN when it says nothing. */
    static String workMode(String hint, String title, String location, String description) {
        if (hint != null && !hint.isBlank()) return hint.trim().toUpperCase(Locale.ROOT);
        String head = (nz(title) + " " + nz(location)).toLowerCase(Locale.ROOT);
        String desc = nz(description).toLowerCase(Locale.ROOT);
        if (desc.length() > 2500) desc = desc.substring(0, 2500);
        String all = head + " " + desc;
        if (HYBRID.matcher(all).find()) return "HYBRID";
        if (head.contains("remote") || REMOTE_STRONG.matcher(desc).find()) return "REMOTE";
        if (ONSITE.matcher(all).find()) return "ONSITE";
        return "UNKNOWN";
    }

    private static final Pattern INTERN = Pattern.compile("\\bintern(?:s|ship)?\\b");

    /** FULL_TIME / CONTRACT / PART_TIME / INTERNSHIP, or null when the posting does not say. */
    static String employmentType(String hint, String title, String description) {
        String h = nz(hint).toLowerCase(Locale.ROOT);
        String t = (nz(title) + " " + h).toLowerCase(Locale.ROOT);
        if (INTERN.matcher(t).find()) return "INTERNSHIP";
        if (h.contains("part")) return "PART_TIME";
        if (h.contains("contract") || h.contains("temporary") || h.contains("freelance")) return "CONTRACT";
        if (h.contains("full")) return "FULL_TIME";
        String d = nz(description).toLowerCase(Locale.ROOT);
        if (d.contains("full-time") || d.contains("full time") || d.contains("fulltime")) return "FULL_TIME";
        if (d.contains("contract position") || d.contains("contract role") || d.contains("fixed term")) return "CONTRACT";
        if (d.contains("part-time") || d.contains("part time")) return "PART_TIME";
        return null;
    }

    /** Minimum years of experience the posting asks for (see JobMatchingService.requiredYears), null when absent. */
    static Integer minYears(String title, String description) {
        String text = (nz(description) + " " + nz(title)).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        int y = JobMatchingService.requiredYears(text);
        return y > 0 ? y : null;
    }
}
