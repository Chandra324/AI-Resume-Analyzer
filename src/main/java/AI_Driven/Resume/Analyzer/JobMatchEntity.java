package AI_Driven.Resume.Analyzer;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * The cached score of one resume against one job. It is reused until the resume text, the job content,
 * the scoring configuration or the embedding model changes.
 */
@Entity
@Table(name = "job_match",
    uniqueConstraints = @UniqueConstraint(name = "uq_match_resume_job", columnNames = {"resumeId", "jobId"}),
    indexes = @Index(name = "ix_match_resume_score", columnList = "resumeId,score"))
@Getter @Setter
public class JobMatchEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "resumeId", nullable = false)
    private Long resumeId;

    @Column(name = "jobId", nullable = false)
    private Long jobId;

    /** Read-only association used by the paged query (join fetch). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "jobId", insertable = false, updatable = false)
    private JobEntity job;

    /** Final score 0-100. */
    private int score;
    /** Rule-based score before the semantic adjustment. */
    private int ruleScore;
    /** Embedding similarity 0-100, null when not computed. */
    private Integer semanticScore;

    @Lob private String matchedSkills;          // "|"-separated
    @Lob private String missingSkills;          // resume skills the posting does not mention
    @Lob private String missingRequired;        // skills the posting requires that the resume does not show
    @Column(length = 1200)
    private String reason;

    // what this row was computed from: any change makes it stale
    @Column(length = 64)  private String resumeHash;
    @Column(length = 64)  private String jobHash;
    @Column(length = 20)  private String configVersion;
    /** Embedding model in use when computed ("" = none). */
    @Column(length = 100) private String embeddingModel;
    /** True when the job was eligible for a semantic score but the per-request embedding budget ran out. */
    private boolean semanticPending;

    private Instant computedAt;
}
