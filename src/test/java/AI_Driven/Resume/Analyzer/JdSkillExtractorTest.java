package AI_Driven.Resume.Analyzer;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class JdSkillExtractorTest {

    private static final String RESUME = "Java developer. Skills: Java, Spring Boot, MySQL.";

    @Test
    void reportsRequiredSkillsTheResumeDoesNotShow() {
        List<String> missing = JdSkillExtractor.requiredMissing("Java Developer",
            "You must know Java and Spring Boot. Experience with Kafka and Docker is required.", RESUME);
        assertTrue(missing.contains("Kafka"));
        assertTrue(missing.contains("Docker"));
        assertFalse(missing.contains("Java"));
        assertFalse(missing.contains("Spring Boot"));
    }

    @Test
    void impliedSkillsAreNotReportedAndVariantsAreReportedOnce() {
        // MySQL on the resume covers a "SQL" requirement; React / React.js are one gap, not two
        List<String> missing = JdSkillExtractor.requiredMissing("Full Stack Developer",
            "Strong SQL skills. Experience with React and React.js is required. Azure and Azure DevOps pipelines.", RESUME);
        assertFalse(missing.contains("SQL"));
        assertEquals(1, missing.stream().filter(s -> s.startsWith("React")).count());
        assertTrue(missing.contains("React.js"));
        assertTrue(missing.contains("Azure DevOps"));
        assertFalse(missing.contains("Azure"));
    }

    @Test
    void niceToHaveSkillsAreNotMandatory() {
        List<String> missing = JdSkillExtractor.requiredMissing("Java Developer",
            "Strong Java skills. Kubernetes is a plus. Nice to have: Terraform.", RESUME);
        assertFalse(missing.contains("Kubernetes"));
        assertFalse(missing.contains("Terraform"));
    }

    @Test
    void javaIsNotFoundInsideJavaScriptAndGenericToolsAreIgnored() {
        List<String> missing = JdSkillExtractor.requiredMissing("Frontend", "JavaScript and Git and Agile are required.", "Python developer");
        assertFalse(missing.contains("Java"));
        assertFalse(missing.contains("Git"));
        assertFalse(missing.contains("Agile"));
        assertTrue(missing.contains("JavaScript"));
    }
}
