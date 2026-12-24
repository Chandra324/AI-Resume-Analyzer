package AI_Driven.Resume.Analyzer;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * One job opening in the local store. The same opening coming from several providers is one row
 * (identified by dedupeKey = company + title + city).
 */
@Entity
@Table(name = "job", indexes = {
    @Index(name = "ix_job_dedupe", columnList = "dedupeKey", unique = true),
    @Index(name = "ix_job_status_posted", columnList = "status,postedAt"),
    @Index(name = "ix_job_provider_status", columnList = "provider,status"),
    @Index(name = "ix_job_last_seen", columnList = "lastSeen")
})
@Getter @Setter
public class JobEntity {

    public enum Status { ACTIVE, CLOSED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64)
    private String dedupeKey;

    /** Hash of the fields that matter for matching (title, company, location, link, description). */
    @Column(nullable = false, length = 64)
    private String contentHash;

    /** Where the data came from: career-portal / adzuna / jsearch / jooble ... */
    @Column(length = 40)
    private String source;
    /** Which sync provider currently owns the record (the highest-priority one that has seen it). */
    @Column(length = 40)
    private String provider;

    @Column(length = 400)
    private String title;
    @Column(length = 300)
    private String company;
    @Column(length = 400)
    private String location;
    @Column(length = 2000)
    private String applyUrl;
    @Lob
    private String description;
    @Column(length = 200)
    private String salaryRange;
    @Column(length = 30)
    private String companyType;

    /** REMOTE / HYBRID / ONSITE / UNKNOWN */
    @Column(length = 10)
    private String workMode;
    /** FULL_TIME / CONTRACT / PART_TIME / INTERNSHIP, null when the posting does not say. */
    @Column(length = 15)
    private String employmentType;
    private Integer minYears;

    /** When the employer posted it (null when the source gives no date). */
    private Instant postedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Status status = Status.ACTIVE;

    private Instant firstSeen;
    private Instant lastSeen;
    private Instant lastUpdated;
    private Instant closedAt;
    /** Consecutive syncs of a complete-listing provider that did not contain this job. */
    private int missedSyncs;

    /** Job embedding (Base64 of float32 values) and the content hash + model it was computed from. */
    @Lob
    private String embedding;
    @Column(length = 100)
    private String embeddingModel;
    @Column(length = 64)
    private String embeddingHash;
}
