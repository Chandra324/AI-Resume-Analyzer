package AI_Driven.Resume.Analyzer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Finds which technical skills a posting REQUIRES that the resume does not show.
 * Deterministic (no AI): known-technology vocabulary + "nice to have" detection. A skill counts as shown by the
 * resume only if the resume text itself mentions it (or a skill that clearly implies it), so nothing is assumed.
 */
final class JdSkillExtractor {

    private JdSkillExtractor() {}

    private static final Pattern OPTIONAL = Pattern.compile(
        "(?i)nice to have|good to have|preferred|bonus|a plus|is plus|plus point|desirable|optional|familiarity|exposure to|added advantage");

    /** Vocabulary entries that are ordinary words/letters in job text and would give false hits. */
    private static boolean ambiguous(String term) {
        return term.length() <= 2 || term.equalsIgnoreCase("Go") || term.equalsIgnoreCase("Express.js")
            || term.equalsIgnoreCase("RAG") || term.equalsIgnoreCase("Spring");
    }

    /** A resume that shows any of the right-hand skills also shows the left-hand one. */
    private static final Map<String, List<String>> IMPLIED_BY = Map.of(
        "SQL", List.of("MySQL", "PostgreSQL", "Oracle", "SQLite", "PL/SQL", "SQL Server", "MariaDB"),
        "Core Java", List.of("Java"),
        "JPA", List.of("Hibernate", "Spring Data JPA"),
        "Hibernate", List.of("JPA", "Spring Data JPA"),
        "React", List.of("React.js", "ReactJS"),
        "React.js", List.of("React", "ReactJS"));

    private static final Map<String, Pattern> PATTERNS = new LinkedHashMap<>();
    static {
        for (String term : ProfileService.VOCAB)
            if (!ambiguous(term) && !ProfileFocus.isGeneric(term)) PATTERNS.put(term, ProfileService.skillPattern(term));
    }

    private static boolean shown(String term, String resume) {
        if (PATTERNS.get(term).matcher(resume).find()) return true;
        for (String other : IMPLIED_BY.getOrDefault(term, List.of()))
            if (ProfileService.skillPattern(other).matcher(resume).find()) return true;
        return false;
    }

    /** Skills required by the posting (outside "nice to have" lines) that the resume does not mention. */
    static List<String> requiredMissing(String title, String description, String resumeText) {
        String jd = (title == null ? "" : title) + "\n" + (description == null ? "" : description);
        String resume = resumeText == null ? "" : resumeText;
        // split into sentences/bullets so "Kafka is a plus." does not make Kafka mandatory
        StringBuilder mandatory = new StringBuilder();
        for (String part : jd.split("(?<=[.;!?\\u2022])\\s+|\\R")) {
            if (!OPTIONAL.matcher(part).find()) mandatory.append(part).append('\n');
        }
        String req = mandatory.toString();

        List<String> found = new ArrayList<>();
        for (Map.Entry<String, Pattern> e : PATTERNS.entrySet())
            if (e.getValue().matcher(req).find() && !shown(e.getKey(), resume)) found.add(e.getKey());

        // "React" and "React.js", "Azure" and "Azure DevOps": report only the more specific one
        List<String> out = new ArrayList<>();
        for (String t : found) {
            boolean covered = false;
            for (String other : found)
                if (other.length() > t.length() && other.toLowerCase().contains(t.toLowerCase())) { covered = true; break; }
            if (!covered) out.add(t);
        }
        return out;
    }
}
