package AI_Driven.Resume.Analyzer;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ProvidersParseTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void jsearchResponseIsMappedAndPrefersTheDirectEmployerLink() throws Exception {
        String json = """
            {"status":"OK","data":[
              {"job_id":"x1","job_title":"Java Backend Developer","employer_name":"Acme",
               "job_city":"Hyderabad","job_state":"Telangana","job_country":"IN","job_is_remote":false,
               "job_apply_link":"https://aggregator.example/apply/1",
               "apply_options":[{"publisher":"LinkedIn","apply_link":"https://linkedin.example/1","is_direct":false},
                                {"publisher":"Acme Careers","apply_link":"https://acme.example/careers/1","is_direct":true}],
               "job_description":"Spring Boot and Kafka","job_posted_at_datetime_utc":"2026-12-02T08:00:00.000Z",
               "job_employment_type":"FULLTIME","job_min_salary":1000000,"job_max_salary":1500000,"job_salary_currency":"INR",
               "job_required_experience":{"required_experience_in_months":36}},
              {"job_title":"","employer_name":"Skipped"},
              {"job_title":"Remote Java Dev","employer_name":"Globex","job_is_remote":true,"job_apply_link":"https://g.example/2"}
            ]}""";
        List<JobMatch> jobs = new JSearchJobProvider().parse(mapper.readTree(json));
        assertEquals(2, jobs.size());
        JobMatch a = jobs.get(0);
        assertEquals("jsearch", a.getSource());
        assertEquals("Acme", a.getCompany());
        assertEquals("Hyderabad, Telangana, IN", a.getLocation());
        assertEquals("https://acme.example/careers/1", a.getApplyUrl());
        assertEquals(3, a.getMinYears());
        assertEquals("FULLTIME", a.getEmploymentType());
        assertTrue(a.getSalaryRange().contains("1000000"));
        JobMatch b = jobs.get(1);
        assertEquals("REMOTE", b.getWorkMode());
        assertEquals("Remote", b.getLocation());
        assertEquals("https://g.example/2", b.getApplyUrl());
    }

    @Test
    void joobleResponseIsMappedAndHtmlIsStripped() throws Exception {
        String json = """
            {"totalCount":2,"jobs":[
              {"title":"Senior &nbsp;<b>Java</b> Developer","location":"Pune","snippet":"Looking for <b>Spring Boot</b> experts...",
               "salary":"","source":"x.com","type":"Full-time","link":"https://jooble.org/desc/123","company":"Initech","updated":"2026-12-01T10:00:00.0000000","id":123}
            ]}""";
        List<JobMatch> jobs = new JoobleJobProvider().parse(mapper.readTree(json));
        assertEquals(1, jobs.size());
        JobMatch j = jobs.get(0);
        assertEquals("jooble", j.getSource());
        assertFalse(j.getTitle().contains("<"));
        assertEquals("Looking for Spring Boot experts...", j.getJobDescription());
        assertEquals("Not disclosed", j.getSalaryRange());
        assertNotNull(JobNormalizer.parseDate(j.getPostedDate()));
    }

    @Test
    void providersWithoutCredentialsReportThemselvesDisabled() {
        assertFalse(new JSearchJobProvider().enabled());
        assertFalse(new JoobleJobProvider().enabled());
    }
}
