package AI_Driven.Resume.Analyzer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;

/**
 * Works out which of the candidate's skills actually define their profile, using only the resume:
 * a skill the resume keeps coming back to (Java, Spring Boot...) outweighs a one-off mention,
 * and generic tools (Git, Agile, HTML...) never drive the search or the relevance checks.
 */
final class ProfileFocus {

    private ProfileFocus() {}

    /** Tools/practices that say nothing about which jobs fit. Lower-case. */
    static final Set<String> GENERIC = Set.of(
        "git", "github", "gitlab", "github copilot", "github actions", "jira", "agile", "scrum", "sdlc",
        "html", "html5", "css", "css3", "bootstrap", "wordpress", "jquery", "postman", "swagger", "maven", "gradle",
        "linux", "junit", "mockito", "apache jmeter", "ms office", "excel", "communication", "ci/cd", "jenkins");

    static boolean isGeneric(String skill) {
        return skill == null || GENERIC.contains(skill.trim().toLowerCase());
    }

    /** Non-generic skills with a weight = how many times the resume mentions them (1..6). Heaviest first. */
    static Map<String, Integer> weights(UserProfile profile) {
        // Weights describe the resume itself. Typed-in skills only ever add to a score (see JobMatchingService),
        // so they are left out here and cannot push other jobs down.
        List<String> skills = new ArrayList<>(profile.getSkills() == null ? List.of() : profile.getSkills());
        if (profile.getUserSkills() != null)
            skills.removeIf(s -> s != null && profile.getUserSkills().stream().anyMatch(s::equalsIgnoreCase));
        String text = profile.getResumeText() == null ? "" : profile.getResumeText();
        // Scoring calls this once per job with the same profile: reuse the last result instead of rescanning the resume.
        WeightsKey key = new WeightsKey(new ArrayList<>(skills), text);
        CachedWeights c = lastWeights;
        if (c != null && c.key().equals(key)) return c.value();
        Map<String, Integer> out = computeWeights(skills, text);
        lastWeights = new CachedWeights(key, out);
        return out;
    }

    private record WeightsKey(List<String> skills, String text) {}
    private record CachedWeights(WeightsKey key, Map<String, Integer> value) {}
    private static volatile CachedWeights lastWeights;

    private static Map<String, Integer> computeWeights(List<String> skills, String text) {
        List<Map.Entry<String, Integer>> entries = new ArrayList<>();
        for (String s : skills) {
            if (s == null || s.isBlank() || isGeneric(s)) continue;
            int count = 0;
            Matcher m = ProfileService.skillPattern(s).matcher(text);
            while (m.find()) count++;
            entries.add(Map.entry(s.trim(), Math.max(1, Math.min(count, 6))));
        }
        // stable sort keeps the resume's own order for equal weights
        entries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : entries) out.putIfAbsent(e.getKey(), e.getValue());
        return java.util.Collections.unmodifiableMap(out);
    }

    /** The n most characteristic skills of this resume. */
    static List<String> primarySkills(UserProfile profile, int n) {
        List<String> all = new ArrayList<>(weights(profile).keySet());
        return all.subList(0, Math.min(n, all.size()));
    }

    /** Lower-case alphanumeric tokens of a job title ("JavaScript" stays one token, so it never matches "java"). */
    static Set<String> tokens(String title) {
        Set<String> out = new java.util.LinkedHashSet<>();
        if (title == null) return out;
        for (String t : title.toLowerCase().split("[^a-z0-9+#]+")) if (!t.isBlank()) out.add(t);
        return out;
    }
}
