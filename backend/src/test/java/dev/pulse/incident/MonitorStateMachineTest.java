package dev.pulse.incident;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pulse.incident.MonitorStateMachine.*;
import dev.pulse.monitor.MonitorStatus;
import org.junit.jupiter.api.Test;

class MonitorStateMachineTest {
    private static final Config CFG = new Config(3, 2, 500);
    private static final Observation OK = new Observation(true, 100, null, false);
    private static final Observation SLOW = new Observation(true, 900, null, false);
    private static final Observation FAIL = new Observation(false, null, "HTTP_SERVER_ERROR", false);

    private static Decision run(State s, Observation... obs) {
        Decision d = null;
        for (Observation o : obs) {
            d = MonitorStateMachine.evaluate(s, CFG, o);
            s = d.next();
        }
        return d;
    }

    @Test
    void firstSuccessMakesPendingOperational() {
        Decision d = MonitorStateMachine.evaluate(new State(MonitorStatus.PENDING, 0, 0, 0), CFG, OK);
        assertThat(d.next().status()).isEqualTo(MonitorStatus.OPERATIONAL);
        assertThat(d.actions()).isEmpty();
    }

    @Test
    void failuresBelowThresholdDoNotOpenIncident() {
        Decision d = run(new State(MonitorStatus.OPERATIONAL, 0, 5, 0), FAIL, FAIL);
        assertThat(d.next().status()).isEqualTo(MonitorStatus.OPERATIONAL);
        assertThat(d.next().failures()).isEqualTo(2);
        assertThat(d.actions()).isEmpty();
    }

    @Test
    void reachingFailureThresholdOpensExactlyOneCriticalIncident() {
        State s = new State(MonitorStatus.OPERATIONAL, 0, 0, 0);
        Decision third = run(s, FAIL, FAIL, FAIL);
        assertThat(third.next().status()).isEqualTo(MonitorStatus.DOWN);
        assertThat(third.actions()).containsExactly(new Open(IncidentType.DOWNTIME, Severity.CRITICAL));
        Decision fourth = MonitorStateMachine.evaluate(third.next(), CFG, FAIL);
        assertThat(fourth.actions()).as("no duplicate incident while already down").isEmpty();
    }

    @Test
    void intermittentFailureResetsCounter() {
        Decision d = run(new State(MonitorStatus.OPERATIONAL, 0, 0, 0), FAIL, FAIL, OK, FAIL, FAIL);
        assertThat(d.next().status()).isEqualTo(MonitorStatus.OPERATIONAL);
        assertThat(d.actions()).isEmpty();
    }

    @Test
    void recoveryRequiresRecoveryThresholdSuccesses() {
        State down = new State(MonitorStatus.DOWN, 5, 0, 0);
        Decision one = MonitorStateMachine.evaluate(down, CFG, OK);
        assertThat(one.next().status()).isEqualTo(MonitorStatus.DOWN);
        assertThat(one.actions()).isEmpty();
        Decision two = MonitorStateMachine.evaluate(one.next(), CFG, OK);
        assertThat(two.next().status()).isEqualTo(MonitorStatus.OPERATIONAL);
        assertThat(two.actions()).containsExactly(new Resolve(IncidentType.DOWNTIME));
    }

    @Test
    void sustainedSlowResponsesDegradeAndFastResponsesRecover() {
        Decision degraded = run(new State(MonitorStatus.OPERATIONAL, 0, 0, 0), SLOW, SLOW, SLOW);
        assertThat(degraded.next().status()).isEqualTo(MonitorStatus.DEGRADED);
        assertThat(degraded.actions()).containsExactly(new Open(IncidentType.LATENCY, Severity.WARNING));

        Decision stillSlowThenFast = run(degraded.next(), OK, SLOW, OK);
        assertThat(stillSlowThenFast.next().status()).as("fast streak broken by slow check").isEqualTo(MonitorStatus.DEGRADED);

        Decision recovered = run(degraded.next(), OK, OK);
        assertThat(recovered.next().status()).isEqualTo(MonitorStatus.OPERATIONAL);
        assertThat(recovered.actions()).containsExactly(new Resolve(IncidentType.LATENCY));
    }

    @Test
    void goingDownWhileDegradedResolvesLatencyIncident() {
        Decision d = run(new State(MonitorStatus.DEGRADED, 0, 0, 3), FAIL, FAIL, FAIL);
        assertThat(d.next().status()).isEqualTo(MonitorStatus.DOWN);
        assertThat(d.actions()).containsExactly(new Resolve(IncidentType.LATENCY), new Open(IncidentType.DOWNTIME, Severity.CRITICAL));
    }

    @Test
    void maintenanceSuppressesIncidents() {
        Observation failInMaint = new Observation(false, null, "CONNECTION_REFUSED", true);
        Decision d = run(new State(MonitorStatus.OPERATIONAL, 0, 0, 0), failInMaint, failInMaint, failInMaint, failInMaint);
        assertThat(d.next().status()).isEqualTo(MonitorStatus.MAINTENANCE);
        assertThat(d.actions()).isEmpty();
        Decision after = MonitorStateMachine.evaluate(d.next(), CFG, OK);
        assertThat(after.next().status()).isEqualTo(MonitorStatus.OPERATIONAL);
    }

    @Test
    void severityDependsOnErrorType() {
        assertThat(MonitorStateMachine.severityFor("CERTIFICATE_EXPIRING")).isEqualTo(Severity.WARNING);
        assertThat(MonitorStateMachine.severityFor("HEARTBEAT_MISSED")).isEqualTo(Severity.MAJOR);
        assertThat(MonitorStateMachine.severityFor("DNS_FAILURE")).isEqualTo(Severity.CRITICAL);
    }

    @Test
    void noLatencyThresholdNeverDegrades() {
        Config cfg = new Config(1, 1, null);
        Decision d = MonitorStateMachine.evaluate(new State(MonitorStatus.OPERATIONAL, 0, 0, 0), cfg, new Observation(true, 99999, null, false));
        assertThat(d.next().status()).isEqualTo(MonitorStatus.OPERATIONAL);
    }
}
