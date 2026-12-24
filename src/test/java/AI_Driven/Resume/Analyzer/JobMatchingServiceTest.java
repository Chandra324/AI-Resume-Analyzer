package AI_Driven.Resume.Analyzer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class JobMatchingServiceTest {

    private JobMatchingService service;
    private UserProfile profile;

    @BeforeEach
    void setUp() {
        // The scoring code never calls the chat client, so a bare mock builder is enough.
        service = new JobMatchingService(mock(ChatClient.Builder.class));

        profile = new UserProfile();
        profile.setYearsOfExperience(3);
        profile.setExperienceLevel("junior");
        profile.setSkills(List.of("Java", "Spring Boot", "Spring Data JPA", "Hibernate",
            "Kafka", "Docker", "MySQL", "PostgreSQL"));
    }

    private JobMatch job(String title, String description) {
        JobMatch j = new JobMatch();
        j.setTitle(title);
        j.setCompany("Acme");
        j.setLocation("Bengaluru");
        j.setJobDescription(description);
        return j;
    }

    private int score(JobMatch j) {
        return service.scoreAndRankJobs(List.of(j), profile).get(0).getMatchScore();
    }

    @Test
    void jobNeedingFarMoreExperienceScoresLow() {
        JobMatch j = job("Java Full Stack Developer",
            "Experience - 6-9 Years. Java, Spring Boot, Hibernate JPA, Kafka, Docker, MySQL, PostgreSQL.");

        assertTrue(score(j) <= 40, "6-9 year role should not rank high for a 3-year profile");
    }

    @Test
    void jobMatchingSkillsAndExperienceScoresHigh() {
        JobMatch j = job("Backend Engineer",
            "1-3 years of experience. Full-time. Java, Spring Boot, Hibernate JPA, Kafka, Docker, MySQL.");

        assertTrue(score(j) >= 70, "a good skill and experience match should rank high");
    }

    @Test
    void jobWithNoCoreSkillIsCapped() {
        JobMatch j = job("Database Reliability Engineer",
            "Own database reliability. Kafka, Docker, MySQL, PostgreSQL. Full-time.");

        assertTrue(score(j) <= 25, "a job with none of Java/Spring Boot/JPA must be capped");
    }

    @Test
    void requiredYearsReadsRangesAndPlusForms() {
        assertEquals(6, JobMatchingService.requiredYears("experience - 6-9 years"));
        assertEquals(5, JobMatchingService.requiredYears("5+ years of experience in java"));
        assertEquals(3, JobMatchingService.requiredYears("minimum 3 yrs experience"));
    }

    @Test
    void requiredYearsIgnoresYearsNotAboutExperience() {
        assertEquals(0, JobMatchingService.requiredYears("a company founded 20 years ago"));
        assertEquals(0, JobMatchingService.requiredYears(""));
    }
}
