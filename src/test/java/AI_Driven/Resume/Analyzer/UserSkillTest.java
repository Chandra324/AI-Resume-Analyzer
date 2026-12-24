package AI_Driven.Resume.Analyzer;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class UserSkillTest {

    private final JobMatchingService scorer = new JobMatchingService(Mockito.mock(ChatClient.Builder.class));

    private static UserProfile profile(List<String> skills, List<String> own) {
        UserProfile p = new UserProfile();
        p.setSkills(skills);
        p.setUserSkills(own);
        p.setResumeText("Java Spring Boot Java Spring Boot");
        return p;
    }

    private int score(UserProfile p, String description) {
        JobMatch j = new JobMatch();
        j.setTitle("Developer");
        j.setJobDescription(description);
        return scorer.scoreOne(j, p).getMatchScore();
    }

    @Test
    void differentSpellingsAndLoneLetters() {
        assertTrue(scorer.mentions("We use React.js and NodeJS", "reactjs"));
        assertTrue(scorer.mentions("We use React.js and NodeJS", "Node"));
        assertTrue(scorer.mentions("Statistics in R or Python", "R"));
        assertFalse(scorer.mentions("Join our R&D centre", "R"));
    }

    @Test
    void typedSkillRaisesJobsThatMentionItAndLeavesOthersAlone() {
        UserProfile before = profile(List.of("Java", "Spring Boot"), null);
        UserProfile after = profile(List.of("Java", "Spring Boot", "Python"), List.of("Python"));
        assertTrue(score(after, "Python services") > score(before, "Python services"));
        assertEquals(score(before, "Java and Spring Boot services"), score(after, "Java and Spring Boot services"));
    }
}
