package AI_Driven.Resume.Analyzer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Per-provider synchronisation bookkeeping: last run, outcome, counts and the next allowed call. */
@Entity
@Table(name = "sync_state")
@Getter @Setter
public class SyncStateEntity {

    @Id @Column(length = 40)
    private String provider;

    private Instant lastRunAt;
    private Instant lastSuccessAt;
    /** OK / FAILED / RATE_LIMITED */
    @Column(length = 20)
    private String lastStatus;
    @Column(length = 500)
    private String lastError;
    private int lastFetched;
    private int lastInserted;
    private int lastUpdated;
    private int lastClosed;
    /** The provider is not called before this instant (min interval or rate-limit back-off). */
    private Instant nextAllowedAt;
}
