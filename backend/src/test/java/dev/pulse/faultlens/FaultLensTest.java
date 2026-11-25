package dev.pulse.faultlens;

import static org.assertj.core.api.Assertions.assertThat;

import dev.pulse.faultlens.FaultLens.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class FaultLensTest {
    static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    static Sample ok(int minute, Integer dns, Integer connect, Integer tls, Integer ttfb) {
        return new Sample(T0.plusSeconds(minute * 60L), true, null, 200, dns, connect, tls, ttfb);
    }

    static Sample fail(int minute, String type, Integer status) {
        return new Sample(T0.plusSeconds(minute * 60L), false, type, status, null, null, null, null);
    }

    @Test
    void noDataYieldsAnEmptyExperimentalReport() {
        Report r = FaultLens.analyze(List.of());
        assertThat(r.experimental()).isTrue();
        assertThat(r.findings()).isEmpty();
        assertThat(r.method()).contains("no machine learning");
    }

    @Test
    void healthyStableMonitorHasNoFindings() {
        List<Sample> s = new ArrayList<>();
        for (int m = 0; m < 300; m++) s.add(ok(m, 5, 10, 20, 80));
        assertThat(FaultLens.analyze(s).findings()).isEmpty();
    }

    @Test
    void attributesFailuresToTheDominantPhaseWithEvidence() {
        List<Sample> s = new ArrayList<>();
        for (int m = 0; m < 30; m++) s.add(ok(m, 5, 10, 20, 80));
        for (int m = 30; m < 55; m++) s.add(fail(m, "HTTP_SERVER_ERROR", 503));
        s.add(fail(55, "REQUEST_TIMEOUT", null));
        s.add(fail(56, "DNS_FAILURE", null));
        Report r = FaultLens.analyze(s);
        Finding f = r.findings().get(0);
        assertThat(f.kind()).isEqualTo("FAILURE_LOCATION");
        assertThat(f.phase()).isEqualTo(Phase.SERVER);
        assertThat(f.confidence()).isEqualTo(Confidence.HIGH);
        assertThat(f.evidence()).containsEntry("failures", 27);
        assertThat(f.evidence().get("httpStatuses").toString()).contains("503=25");
        assertThat(r.findings()).noneMatch(x -> x.kind().equals("INTERMITTENT"));
    }

    @Test
    void mixedFailuresAreNotForcedIntoOnePhase() {
        List<Sample> s = List.of(fail(1, "DNS_FAILURE", null), fail(2, "TLS_ERROR", null), fail(3, "CONNECTION_REFUSED", null),
                fail(4, "UNEXPECTED_CONTENT", 200), ok(5, 1, 1, 1, 1));
        Finding f = FaultLens.analyze(s).findings().get(0);
        assertThat(f.kind()).isEqualTo("MIXED_FAILURES");
        assertThat(f.confidence()).isEqualTo(Confidence.LOW);
    }

    @Test
    void alternatingResultsAreReportedAsIntermittent() {
        List<Sample> s = new ArrayList<>();
        for (int m = 0; m < 40; m++) s.add(m % 3 == 0 ? fail(m, "CONNECTION_TIMEOUT", null) : ok(m, 5, 10, 20, 80));
        Report r = FaultLens.analyze(s);
        assertThat(r.findings()).anyMatch(f -> f.kind().equals("INTERMITTENT"));
        assertThat(r.findings().get(0).phase()).isEqualTo(Phase.CONNECTION);
    }

    @Test
    void flagsOnlyPhasesThatRegressedClearly() {
        List<Sample> s = new ArrayList<>();
        for (int m = 0; m < 600; m += 5) s.add(ok(m, 5, 10, 20, 80));          // baseline (> 1 h before the end)
        for (int m = 610; m < 670; m += 2) s.add(ok(m, 6, 12, 30, 400));       // last hour: TTFB 5x, TLS +10 ms only
        Report r = FaultLens.analyze(s);
        assertThat(r.findings()).hasSize(1);
        Finding f = r.findings().get(0);
        assertThat(f.kind()).isEqualTo("LATENCY_REGRESSION");
        assertThat(f.phase()).isEqualTo(Phase.SERVER);
        assertThat(f.evidence()).containsEntry("recentMedianMs", 400L).containsEntry("baselineMedianMs", 80L);
        assertThat(f.detail()).contains("5.0x");
    }

    @Test
    void tooFewSamplesNeverProduceALatencyFinding() {
        List<Sample> s = new ArrayList<>();
        for (int m = 0; m < 600; m += 60) s.add(ok(m, 5, 10, 20, 80));
        for (int m = 620; m < 640; m += 5) s.add(ok(m, 5, 10, 20, 900));
        assertThat(FaultLens.analyze(s).findings()).isEmpty();
    }

    @Test
    void everyErrorTypeMapsToAPhase() {
        for (var e : dev.pulse.worker.ErrorType.values()) assertThat(FaultLens.phaseOf(e.name())).isNotEqualTo(Phase.UNKNOWN);
        assertThat(FaultLens.phaseOf(null)).isEqualTo(Phase.UNKNOWN);
        assertThat(FaultLens.phaseOf("SOMETHING_NEW")).isEqualTo(Phase.UNKNOWN);
    }

    @Test
    void medianAndConfidenceBoundaries() {
        assertThat(FaultLens.median(new int[]{3, 1, 2})).isEqualTo(2.0);
        assertThat(FaultLens.median(new int[]{4, 1, 3, 2})).isEqualTo(2.5);
        assertThat(FaultLens.confidence(4)).isEqualTo(Confidence.LOW);
        assertThat(FaultLens.confidence(5)).isEqualTo(Confidence.MEDIUM);
        assertThat(FaultLens.confidence(20)).isEqualTo(Confidence.HIGH);
    }
}
