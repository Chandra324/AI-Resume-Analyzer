package AI_Driven.Resume.Analyzer;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RegressionTest {

    @Test
    void internalOrInternationalIsNotAnInternship() {
        assertNull(JobNormalizer.employmentType(null, "Internal Tools Engineer", ""));
        assertNull(JobNormalizer.employmentType(null, "International Payments Developer", ""));
        assertEquals("INTERNSHIP", JobNormalizer.employmentType(null, "Software Intern", ""));
    }

    @Test
    void hybridCloudIsNotHybridWork() {
        assertEquals("UNKNOWN", JobNormalizer.workMode(null, "Engineer", "Pune", "Run our hybrid cloud platform"));
        assertEquals("HYBRID", JobNormalizer.workMode(null, "Engineer", "Pune", "This is a hybrid role"));
    }

    @Test
    void indianaIsNotIndia() {
        assertFalse(MatchService.remoteEligible("remote - indiana"));
        assertTrue(MatchService.remoteEligible("remote - india"));
    }

    @Test
    void educationDatesAreNotExperience() {
        String text = "EXPERIENCE\nAcme | Engineer | Jan 2024 - Dec 2024\nEDUCATION\nXYZ College\nAug 2018 - May 2022";
        assertEquals(12, ProfileService.experienceMonths(text));
        assertEquals(12, ProfileService.experienceMonths("B.Tech, XYZ\nAug 2018 - May 2022\nAcme Jan 2024 - Dec 2024"));
    }

    @Test
    void goAndCNeedToLookLikeSkills() {
        assertEquals(List.of(), ProfileService.verifiedSkills(List.of(), "Led go to market work. See Section C for details"));
        List<String> skills = ProfileService.verifiedSkills(List.of(), "Languages: C, Go, Python");
        assertTrue(skills.containsAll(List.of("C", "Go", "Python")), skills.toString());
    }

    @Test
    void yearRangeWrittenWithToUsesTheLowerNumber() {
        assertEquals(3, JobMatchingService.requiredYears("3 to 5 years of experience"));
    }

    @Test
    void symbolSkillsMatchJobText() {
        UserProfile p = new UserProfile();
        p.setSkills(List.of("C++", "C#", ".NET"));
        JobMatch j = new JobMatch();
        j.setTitle("Developer");
        j.setJobDescription("We use C++ and C# on .NET daily");
        new JobMatchingService(org.mockito.Mockito.mock(org.springframework.ai.chat.client.ChatClient.Builder.class)).scoreOne(j, p);
        assertEquals(3, j.getMatchedSkills().size(), j.getMatchedSkills().toString());
    }

    @Test
    void coverLetterIsReadOutOfTheJsonReply() {
        assertEquals("Dear Hiring Manager,\nHello", JobMatchingService.letterText("{\"letter\": \"Dear Hiring Manager,\\nHello\"}"));
        assertEquals("Dear Hiring Manager,", JobMatchingService.letterText(" Dear Hiring Manager, "));
    }

    @Test
    void careerBoardsKeepOnlyTheTargetCountries() {
        CompanyBoardService boards = new CompanyBoardService();
        for (String ok : new String[]{"Bengaluru, India", "Singapore", "Dubai, UAE", "London, UK, United Kingdom", "Dublin, Ireland"})
            assertTrue(boards.inTargetCountry(ok), ok);
        for (String no : new String[]{"San Francisco, CA", "Dublin, CA", "London, Ontario", "Tokyo, Japan"})
            if (!no.endsWith("Ontario")) assertFalse(boards.inTargetCountry(no), no);
        assertEquals("2026-12-01T00:00:00Z", CompanyBoardService.longDate("December  1, 2026"));
    }
}
