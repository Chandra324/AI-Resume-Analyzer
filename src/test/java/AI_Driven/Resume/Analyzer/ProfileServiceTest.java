package AI_Driven.Resume.Analyzer;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProfileServiceTest {

    @Test
    void yearsNextToExperienceBeatAStrayFigure() {
        String resume = "Built Kafka consumers for 2 years.\nSoftware Engineer with 4+ years of professional experience.";
        assertEquals(4, ProfileService.explicitYears(resume));
    }

    @Test
    void largestExperienceFigureIsTheTotal() {
        String resume = "6 years of experience overall, including 2 years of experience with React.";
        assertEquals(6, ProfileService.explicitYears(resume));
    }

    @Test
    void withoutAnExperienceSentenceTheFirstFigureIsUsed() {
        assertEquals(3, ProfileService.explicitYears("Worked 3 years at Acme."));
        assertEquals(-1, ProfileService.explicitYears("No numbers here."));
    }

    @Test
    void skillsAreListedInTheOrderTheResumeMentionsThem() {
        String resume = "Skills: Docker, then Java and Kafka.";
        assertEquals(List.of("Docker", "Java", "Kafka"),
            ProfileService.inResumeOrder(List.of("Kafka", "Java", "Docker"), resume));
    }
}
