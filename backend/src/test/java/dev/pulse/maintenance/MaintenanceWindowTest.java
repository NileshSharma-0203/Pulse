package dev.pulse.maintenance;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MaintenanceWindowTest {
    private static MaintenanceWindow window(String start, String end, Map<String, Object> rc) {
        MaintenanceWindow w = new MaintenanceWindow();
        w.setStartsAt(Instant.parse(start));
        w.setEndsAt(Instant.parse(end));
        w.setRecurrenceConfig(rc);
        return w;
    }

    @Test
    void oneOffWindow() {
        var w = window("2026-01-01T02:00:00Z", "2026-01-01T03:00:00Z", null);
        assertThat(MaintenanceService.covers(w, Instant.parse("2026-01-01T02:30:00Z"))).isTrue();
        assertThat(MaintenanceService.covers(w, Instant.parse("2026-01-01T03:00:00Z"))).isFalse();
        assertThat(MaintenanceService.covers(w, Instant.parse("2026-01-02T02:30:00Z"))).isFalse();
    }

    @Test
    void dailyRecurrence() {
        var w = window("2026-01-01T02:00:00Z", "2026-01-01T03:00:00Z", Map.of("frequency", "DAILY"));
        assertThat(MaintenanceService.covers(w, Instant.parse("2026-03-15T02:59:00Z"))).isTrue();
        assertThat(MaintenanceService.covers(w, Instant.parse("2026-03-15T03:01:00Z"))).isFalse();
        assertThat(MaintenanceService.covers(w, Instant.parse("2025-12-31T02:30:00Z"))).isFalse();
    }

    @Test
    void weeklyRecurrenceWithUntil() {
        var w = window("2026-01-04T22:00:00Z", "2026-01-05T01:00:00Z", Map.of("frequency", "WEEKLY", "until", "2026-02-01T00:00:00Z"));
        assertThat(MaintenanceService.covers(w, Instant.parse("2026-01-12T00:30:00Z"))).isTrue();
        assertThat(MaintenanceService.covers(w, Instant.parse("2026-01-13T00:30:00Z"))).isFalse();
        assertThat(MaintenanceService.covers(w, Instant.parse("2026-02-09T00:30:00Z"))).isFalse();
    }
}
