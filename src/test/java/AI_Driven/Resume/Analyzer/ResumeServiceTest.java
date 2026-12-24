package AI_Driven.Resume.Analyzer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@DataJpaTest
class ResumeServiceTest {

    @Autowired ResumeRepository repo;
    ProfileService profileService;
    ResumeService service;

    private static UserProfile profile(String name) {
        UserProfile p = new UserProfile();
        p.setFullName(name);
        p.setSummary("A developer.");
        p.setSkills(List.of("Java", "Spring Boot"));
        p.setTargetRoles(List.of("Java Developer"));
        p.setYearsOfExperience(3);
        p.setExperienceLevel("junior");
        return p;
    }

    @BeforeEach
    void setUp() {
        profileService = mock(ProfileService.class);
        when(profileService.buildProfile(anyString())).thenAnswer(i -> profile("Asha"));
        service = new ResumeService(repo, profileService);
    }

    @Test
    void unchangedResumeIsNotSentToTheModelAgain() {
        ResumeService.Result first = service.getOrCreate("Asha\nJava developer\nSkills: Java, Spring Boot", "asha.pdf");
        assertFalse(first.cached());
        // same text, different whitespace/line endings and a different file name: still the same resume
        ResumeService.Result second = service.getOrCreate("Asha\r\nJava   developer \r\nSkills: Java, Spring Boot\r\n", "copy.pdf");
        assertTrue(second.cached());
        assertEquals(first.resume().getId(), second.resume().getId());
        assertEquals("Asha", second.profile().getFullName());
        verify(profileService, times(1)).buildProfile(anyString());
        assertEquals(1, repo.count());
    }

    @Test
    void modifiedResumeWithTheSameFileNameIsUpdatedInPlace() {
        ResumeService.Result first = service.getOrCreate("Asha Java developer v1", "asha.pdf");
        Long firstId = first.resume().getId();
        String firstHash = first.resume().getContentHash();
        ResumeService.Result second = service.getOrCreate("Asha Java developer v2 with Kafka", "asha.pdf");
        assertFalse(second.cached());
        assertEquals(firstId, second.resume().getId());
        assertNotEquals(firstHash, second.resume().getContentHash());
        assertEquals(1, repo.count());
        verify(profileService, times(2)).buildProfile(anyString());
    }

    @Test
    void differentFileNamesAreSeparateResumes() {
        service.getOrCreate("Resume one text", "one.pdf");
        service.getOrCreate("Resume two text", "two.pdf");
        assertEquals(2, repo.count());
    }

    @Test
    void degradedExtractionIsRetriedInsteadOfCachedForever() {
        UserProfile degraded = new UserProfile();            // no name, no summary = parse-failure fallback
        degraded.setSkills(List.of("Java"));
        degraded.setTargetRoles(List.of("Java Developer"));
        when(profileService.buildProfile(anyString())).thenReturn(degraded).thenAnswer(i -> profile("Asha"));
        ResumeService.Result first = service.getOrCreate("some resume text", "r.pdf");
        assertTrue(first.resume().isDegraded());
        ResumeService.Result second = service.getOrCreate("some resume text", "r.pdf");
        assertFalse(second.cached());
        assertFalse(second.resume().isDegraded());
        verify(profileService, times(2)).buildProfile(anyString());
    }

    @Test
    void outdatedExtractorVersionTriggersReExtraction() {
        ResumeService.Result first = service.getOrCreate("versioned resume", "v.pdf");
        ResumeEntity r = repo.findById(first.resume().getId()).orElseThrow();
        r.setExtractorVersion(ResumeService.EXTRACTOR_VERSION - 1);
        repo.saveAndFlush(r);
        assertFalse(service.getOrCreate("versioned resume", "v.pdf").cached());
        assertTrue(service.getOrCreate("versioned resume", "v.pdf").cached());
    }

    @Test
    void emptyTextIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> service.getOrCreate("  \n ", "x.pdf"));
    }
}
