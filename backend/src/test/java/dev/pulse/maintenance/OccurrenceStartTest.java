package dev.pulse.maintenance;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OccurrenceStartTest {
    static MaintenanceWindow w(Map<String, Object> rc) {
        MaintenanceWindow w = new MaintenanceWindow();
        w.setStartsAt(Instant.parse("2026-01-05T02:00:00Z"));
        w.setEndsAt(Instant.parse("2026-01-05T03:00:00Z"));
        w.setRecurrenceConfig(rc);
        return w;
    }

    @Test
    void occurrenceStartForOneOffDailyAndWeekly() {
        assertThat(MaintenanceService.occurrenceStart(w(null), Instant.parse("2026-03-01T00:00:00Z"))).isEqualTo("2026-01-05T02:00:00Z");
        assertThat(MaintenanceService.occurrenceStart(w(Map.of("frequency", "DAILY")), Instant.parse("2026-01-09T02:30:00Z")))
                .isEqualTo("2026-01-09T02:00:00Z");
        assertThat(MaintenanceService.occurrenceStart(w(Map.of("frequency", "WEEKLY")), Instant.parse("2026-01-13T02:30:00Z")))
                .isEqualTo("2026-01-12T02:00:00Z");
        assertThat(MaintenanceService.occurrenceStart(w(Map.of("frequency", "DAILY")), Instant.parse("2026-01-01T00:00:00Z")))
                .as("before the first occurrence").isEqualTo("2026-01-05T02:00:00Z");
    }
}
