package dev.pulse.incident;

import dev.pulse.monitor.MonitorStatus;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure monitor health state machine (no I/O), so every transition is unit-testable.
 *
 * <ul>
 *   <li>Failures: {@code failureThreshold} consecutive failures → DOWN and a DOWNTIME incident.</li>
 *   <li>Recovery: {@code recoveryThreshold} consecutive successes while DOWN → OPERATIONAL, incident resolved.</li>
 *   <li>Latency: {@code failureThreshold} consecutive successful-but-slow checks → DEGRADED and a
 *       LATENCY incident; {@code recoveryThreshold} consecutive fast checks clear it.</li>
 *   <li>Maintenance: results are recorded but never change incidents.</li>
 * </ul>
 */
public final class MonitorStateMachine {
    private MonitorStateMachine() {}

    public enum IncidentType { DOWNTIME, LATENCY }
    public enum Severity { INFORMATIONAL, WARNING, MAJOR, CRITICAL }

    public record State(MonitorStatus status, int failures, int successes, int slow) {}

    public record Config(int failureThreshold, int recoveryThreshold, Integer latencyThresholdMs) {}

    public record Observation(boolean successful, Integer responseTimeMs, String errorType, boolean inMaintenance) {}

    public sealed interface Action permits Open, Resolve {}
    public record Open(IncidentType type, Severity severity) implements Action {}
    public record Resolve(IncidentType type) implements Action {}

    public record Decision(State next, List<Action> actions) {
        public boolean statusChanged(State prev) {
            return prev.status() != next.status();
        }
    }

    public static Decision evaluate(State s, Config c, Observation o) {
        List<Action> actions = new ArrayList<>();
        if (o.inMaintenance()) {
            return new Decision(new State(MonitorStatus.MAINTENANCE, 0, 0, 0), actions);
        }
        MonitorStatus status = s.status();
        int failures = s.failures();
        int successes = s.successes();
        int slow = s.slow();

        if (!o.successful()) {
            failures++;
            successes = 0;
            slow = 0;
            if (failures >= c.failureThreshold() && status != MonitorStatus.DOWN) {
                if (status == MonitorStatus.DEGRADED) actions.add(new Resolve(IncidentType.LATENCY));
                actions.add(new Open(IncidentType.DOWNTIME, severityFor(o.errorType())));
                status = MonitorStatus.DOWN;
            }
            return new Decision(new State(status, failures, successes, slow), actions);
        }

        failures = 0;
        boolean isSlow = c.latencyThresholdMs() != null && o.responseTimeMs() != null && o.responseTimeMs() > c.latencyThresholdMs();
        if (isSlow) {
            slow++;
            successes = status == MonitorStatus.DEGRADED ? 0 : successes + 1;
        } else {
            slow = 0;
            successes++;
        }

        switch (status) {
            case DOWN -> {
                if (successes >= c.recoveryThreshold()) {
                    actions.add(new Resolve(IncidentType.DOWNTIME));
                    status = MonitorStatus.OPERATIONAL;
                    successes = 0; // fast-streak counting restarts for latency recovery
                    if (slow >= c.failureThreshold()) {
                        actions.add(new Open(IncidentType.LATENCY, Severity.WARNING));
                        status = MonitorStatus.DEGRADED;
                    }
                }
            }
            case DEGRADED -> {
                if (!isSlow && successes >= c.recoveryThreshold()) {
                    actions.add(new Resolve(IncidentType.LATENCY));
                    status = MonitorStatus.OPERATIONAL;
                }
            }
            default -> { // PENDING, OPERATIONAL, UNKNOWN, MAINTENANCE, PAUSED
                if (slow >= c.failureThreshold()) {
                    actions.add(new Open(IncidentType.LATENCY, Severity.WARNING));
                    status = MonitorStatus.DEGRADED;
                    successes = 0;
                } else {
                    status = MonitorStatus.OPERATIONAL;
                }
            }
        }
        return new Decision(new State(status, failures, successes, slow), actions);
    }

    static Severity severityFor(String errorType) {
        if ("CERTIFICATE_EXPIRING".equals(errorType)) return Severity.WARNING;
        if ("HEARTBEAT_MISSED".equals(errorType)) return Severity.MAJOR;
        return Severity.CRITICAL;
    }
}
