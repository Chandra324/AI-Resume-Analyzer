package AI_Driven.Resume.Analyzer;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

public interface JobMatchRepository extends JpaRepository<JobMatchEntity, Long> {

    List<JobMatchEntity> findByResumeId(Long resumeId);

    @Transactional
    void deleteByResumeId(Long resumeId);

    /** One page of a resume's matches over ACTIVE jobs, filtered and ranked in the database. */
    @Query(value = "select m from JobMatchEntity m join fetch m.job j "
        + "where m.resumeId = :rid and j.status = :active and m.score >= :minScore "
        + "and (:mode = '' or j.workMode = :mode) "
        + "and (:loc = '' or lower(j.location) like concat('%', :loc, '%')) "
        + "and (:company = '' or lower(j.company) like concat('%', :company, '%')) "
        + "and coalesce(j.postedAt, j.firstSeen) >= :since "
        + "order by m.score desc, coalesce(j.postedAt, j.firstSeen) desc, j.id desc",
        countQuery = "select count(m) from JobMatchEntity m join m.job j "
        + "where m.resumeId = :rid and j.status = :active and m.score >= :minScore "
        + "and (:mode = '' or j.workMode = :mode) "
        + "and (:loc = '' or lower(j.location) like concat('%', :loc, '%')) "
        + "and (:company = '' or lower(j.company) like concat('%', :company, '%')) "
        + "and coalesce(j.postedAt, j.firstSeen) >= :since")
    Page<JobMatchEntity> page(@Param("rid") Long resumeId, @Param("active") JobEntity.Status active,
                              @Param("minScore") int minScore, @Param("mode") String workMode,
                              @Param("loc") String location, @Param("company") String company,
                              @Param("since") Instant since, Pageable pageable);

    @Query("select count(m) from JobMatchEntity m join m.job j "
        + "where m.resumeId = :rid and j.status = :active and m.score >= :minScore")
    long countActiveAtLeast(@Param("rid") Long resumeId, @Param("active") JobEntity.Status active,
                            @Param("minScore") int minScore);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from JobMatchEntity m where m.jobId in "
        + "(select j.id from JobEntity j where j.status = :closed and j.closedAt < :before)")
    int deleteForPurgedJobs(@Param("before") Instant before, @Param("closed") JobEntity.Status closed);
}
