package AI_Driven.Resume.Analyzer;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * A resume the user has analysed. Keyed by the hash of its text: the same text never goes through the LLM twice.
 * The extracted profile (JSON) and the resume embedding are stored with the version that produced them, so they
 * are recomputed only when the text, the extraction logic or the embedding model changes.
 */
@Entity
@Table(name = "resume", indexes = {
    @Index(name = "ix_resume_hash", columnList = "contentHash", unique = true),
    @Index(name = "ix_resume_file", columnList = "fileName"),
    @Index(name = "ix_resume_used", columnList = "lastUsedAt")
})
@Getter @Setter
public class ResumeEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64)
    private String contentHash;

    @Column(length = 300)
    private String fileName;

    @Lob @Column(nullable = false)
    private String resumeText;

    /** UserProfile as JSON (what the LLM extracted, after verification against the text). */
    @Lob
    private String profileJson;

    /** Skills the user typed in, "|"-separated. Kept apart from profileJson so re-extraction never drops them. */
    @Column(length = 2000)
    private String userSkills;

    /** Version of the extraction prompt/logic that produced profileJson. */
    private int extractorVersion;

    /** True when the LLM answer could not be parsed and a vocabulary-only fallback was stored: retried next time. */
    private boolean degraded;

    /** Resume embedding (Base64 of float32 values) and what it was computed from. */
    @Lob
    private String embedding;
    @Column(length = 100)
    private String embeddingModel;
    @Column(length = 64)
    private String embeddingHash;

    private Instant createdAt;
    private Instant updatedAt;
    private Instant lastUsedAt;
}
