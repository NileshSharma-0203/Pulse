package dev.pulse.statuspage;

import dev.pulse.config.Roles;
import dev.pulse.maintenance.MaintenanceService;
import dev.pulse.maintenance.MaintenanceService.MaintenanceRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Notifier-role jobs: deliver subscriber emails and announce maintenance windows as they start. */
@Component
@Roles("notifier")
public class StatusSubscriptionJobs {
    private static final Logger log = LoggerFactory.getLogger(StatusSubscriptionJobs.class);
    private final StatusSubscriptionService subscriptions;
    private final MaintenanceRepository windows;
    private final TransactionTemplate tx;

    public StatusSubscriptionJobs(StatusSubscriptionService subscriptions, MaintenanceRepository windows, TransactionTemplate tx) {
        this.subscriptions = subscriptions;
        this.windows = windows;
        this.tx = tx;
    }

    @Scheduled(fixedDelayString = "${pulse.subscriptions.poll-ms:5000}")
    public void deliver() {
        try {
            while (subscriptions.deliverBatch(50) == 50) {
                // keep draining
            }
        } catch (Exception e) {
            log.warn("Subscriber delivery failed: {}", e.getMessage());
        }
    }

    /** Every minute: windows (incl. recurring occurrences) that began within the last 2 minutes. */
    @Scheduled(fixedDelay = 60_000, initialDelay = 15_000)
    public void maintenanceStarted() {
        Instant now = Instant.now();
        Instant before = now.minus(Duration.ofMinutes(2));
        tx.executeWithoutResult(s -> windows.findAll().forEach(w -> {
            if (MaintenanceService.covers(w, now) && !MaintenanceService.covers(w, before)) {
                Instant occurrence = MaintenanceService.occurrenceStart(w, now);
                for (UUID monitorId : w.getMonitorIds()) {
                    subscriptions.enqueueForMonitor(monitorId, null, "MAINTENANCE_STARTED",
                            "maint:" + w.getId() + ":" + occurrence.getEpochSecond(), true);
                }
            }
        }));
    }
}
