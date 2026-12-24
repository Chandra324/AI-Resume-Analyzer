package AI_Driven.Resume.Analyzer;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class JobNormalizerTest {

    private static JobMatch job(String title, String company, String location) {
        JobMatch j = new JobMatch();
        j.setTitle(title);
        j.setCompany(company);
        j.setLocation(location);
        return j;
    }

    @Test
    void sameOpeningFromTwoSourcesGetsTheSameKey() {
        String a = JobNormalizer.dedupeKey(job("Java Developer", "Acme Corp", "Hyderabad, Telangana, India"));
        String b = JobNormalizer.dedupeKey(job("java  developer", "ACME CORP.", "Hyderabad"));
        String c = JobNormalizer.dedupeKey(job("Java Developer", "Acme Corp", "Pune, India"));
        assertEquals(a, b);
        assertNotEquals(a, c);
    }

    @Test
    void contentHashChangesWhenDescriptionChanges() {
        JobMatch j = job("Java Developer", "Acme", "Pune");
        j.setJobDescription("Spring Boot");
        String h1 = JobNormalizer.contentHash(j);
        assertEquals(h1, JobNormalizer.contentHash(j));
        j.setJobDescription("Spring Boot and Kafka");
        assertNotEquals(h1, JobNormalizer.contentHash(j));
    }

    @Test
    void parsesTheDateFormatsProvidersUse() {
        assertEquals(Instant.parse("2026-12-02T09:30:00Z"), JobNormalizer.parseDate("2026-12-02T09:30:00Z"));
        assertEquals(Instant.parse("2026-12-01T19:07:21Z"), JobNormalizer.parseDate("2026-12-01T14:07:21-05:00"));
        assertEquals(Instant.parse("2026-12-02T00:00:00Z"), JobNormalizer.parseDate("2026-12-02"));
        assertEquals(Instant.ofEpochSecond(1_700_000_000L), JobNormalizer.parseDate("1700000000"));
        assertNull(JobNormalizer.parseDate(""));
        assertNull(JobNormalizer.parseDate("yesterday"));
    }

    @Test
    void workModeSaysUnknownWhenTheTextDoesNotSay() {
        assertEquals("REMOTE", JobNormalizer.workMode(null, "Java Developer", "Remote - India", ""));
        assertEquals("HYBRID", JobNormalizer.workMode(null, "Java Developer", "Pune", "This is a hybrid role, 3 days in office"));
        assertEquals("ONSITE", JobNormalizer.workMode(null, "Java Developer", "Pune", "Candidates must work from office"));
        assertEquals("UNKNOWN", JobNormalizer.workMode(null, "Java Developer", "Pune", "We build tooling for remote teams"));
        assertEquals("REMOTE", JobNormalizer.workMode("remote", "Java Developer", "Pune", ""));
    }

    @Test
    void employmentTypeAndMinYears() {
        assertEquals("INTERNSHIP", JobNormalizer.employmentType(null, "Software Intern", ""));
        assertEquals("FULL_TIME", JobNormalizer.employmentType("FULLTIME", "Dev", ""));
        assertEquals("CONTRACT", JobNormalizer.employmentType("Contractor", "Dev", ""));
        assertNull(JobNormalizer.employmentType(null, "Dev", "nothing about it"));
        assertEquals(3, JobNormalizer.minYears("Java Developer", "Requires 3+ years of experience in Java"));
        assertNull(JobNormalizer.minYears("Java Developer", "Company founded 20 years ago"));
    }
}
