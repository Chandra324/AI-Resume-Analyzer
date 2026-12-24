package AI_Driven.Resume.Analyzer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExperienceMonthsTest {

    @Test
    void sumsWorkHistoryRangesInclusive() {
        String text = "Anko GCC | Engineer | Dec 2025 - Mar 2026\n"
            + "Stellar | Analyst | Mar 2024 - Sep 2025\n"
            + "Delhi Web Hosting | Software Engineer | Aug 2023 - Mar 2024\n"
            + "Delhi Web Hosting | Software Engineer | Nov 2021 - Feb 2023\n"
            + "B.Tech | 2018 - 2022";
        // 4 + 19 + 8 + 16, minus Mar 2024 which two jobs share: 46 months
        assertEquals(46, ProfileService.experienceMonths(text));
    }

    @Test
    void overlappingJobsAreNotCountedTwice() {
        assertEquals(12, ProfileService.experienceMonths("A Jan 2022 - Dec 2022\nB Jun 2022 - Sep 2022"));
    }

    @Test
    void noDatesMeansZero() {
        assertEquals(0, ProfileService.experienceMonths("4+ years of experience"));
    }
}
