package AI_Driven.Resume.Analyzer;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ResumeRepository extends JpaRepository<ResumeEntity, Long> {
    Optional<ResumeEntity> findByContentHash(String contentHash);
    Optional<ResumeEntity> findFirstByFileNameOrderByLastUsedAtDesc(String fileName);
    Optional<ResumeEntity> findFirstByOrderByLastUsedAtDesc();
    List<ResumeEntity> findTop20ByOrderByLastUsedAtDesc();
}
