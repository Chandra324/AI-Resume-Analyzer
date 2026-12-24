package AI_Driven.Resume.Analyzer;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface JobRepository extends JpaRepository<JobEntity, Long> {

    List<JobEntity> findByDedupeKeyIn(Collection<String> keys);

    List<JobEntity> findByStatus(JobEntity.Status status);

    long countByStatus(JobEntity.Status status);

    /** Targeted update so a concurrent sync edit of the same row is never overwritten. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update JobEntity j set j.embedding = :emb, j.embeddingModel = :model, j.embeddingHash = :hash where j.id = :id")
    int saveEmbedding(@Param("id") Long id, @Param("emb") String embedding, @Param("model") String model,
                      @Param("hash") String contentHash);

    /** A complete-listing provider ran and did not contain these jobs. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update JobEntity j set j.missedSyncs = j.missedSyncs + 1 "
        + "where j.status = :active and j.provider = :provider and j.lastSeen < :runStart")
    int incrementMissed(@Param("provider") String provider, @Param("runStart") Instant runStart,
                        @Param("active") JobEntity.Status active);

    /** Same, limited to companies whose board was fetched successfully. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update JobEntity j set j.missedSyncs = j.missedSyncs + 1 "
        + "where j.status = :active and j.provider = :provider and j.lastSeen < :runStart and j.company in :companies")
    int incrementMissedFor(@Param("provider") String provider, @Param("runStart") Instant runStart,
                           @Param("active") JobEntity.Status active, @Param("companies") Collection<String> companies);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update JobEntity j set j.status = :closed, j.closedAt = :now "
        + "where j.status = :active and j.provider = :provider and j.missedSyncs >= :limit")
    int closeMissed(@Param("provider") String provider, @Param("limit") int limit, @Param("now") Instant now,
                    @Param("active") JobEntity.Status active, @Param("closed") JobEntity.Status closed);

    /** Nobody has listed the job for a long time. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update JobEntity j set j.status = :closed, j.closedAt = :now "
        + "where j.status = :active and j.lastSeen < :cutoff")
    int closeStale(@Param("cutoff") Instant cutoff, @Param("now") Instant now,
                   @Param("active") JobEntity.Status active, @Param("closed") JobEntity.Status closed);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from JobEntity j where j.status = :closed and j.closedAt < :before")
    int purgeClosed(@Param("before") Instant before, @Param("closed") JobEntity.Status closed);
}
