package AI_Driven.Resume.Analyzer;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SyncStateRepository extends JpaRepository<SyncStateEntity, String> {
}
