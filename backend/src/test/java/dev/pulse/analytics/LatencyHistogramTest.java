package dev.pulse.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.time.Instant;
import java.util.Random;
import org.junit.jupiter.api.Test;

class LatencyHistogramTest {
    @Test
    void bucketBoundariesAreInclusiveUpper() {
        assertThat(LatencyHistogram.bucketOf(0)).isZero();
        assertThat(LatencyHistogram.bucketOf(25)).isZero();
        assertThat(LatencyHistogram.bucketOf(26)).isEqualTo(1);
        assertThat(LatencyHistogram.bucketOf(1_000_000)).isEqualTo(LatencyHistogram.BOUNDS.length);
    }

    @Test
    void mergedHistogramsGiveTheSamePercentilesAsOneHistogram() {
        Random r = new Random(42);
        LatencyHistogram all = new LatencyHistogram(), a = new LatencyHistogram(), b = new LatencyHistogram();
        for (int i = 0; i < 10_000; i++) {
            int v = (int) Math.abs(r.nextGaussian() * 120 + 180);
            all.add(v);
            (i % 2 == 0 ? a : b).add(v);
        }
        LatencyHistogram merged = new LatencyHistogram();
        merged.merge(a.toList());
        merged.merge(b.toList());
        assertThat(merged.total()).isEqualTo(10_000);
        assertThat(merged.percentile(0.95)).isEqualTo(all.percentile(0.95));
        assertThat(merged.percentile(0.50)).isCloseTo(180.0, within(30.0));
    }

    @Test
    void emptyHistogramHasNoPercentile() {
        assertThat(new LatencyHistogram().percentile(0.99)).isNull();
    }

    @Test
    void parsesStoredHistogram() {
        assertThat(AnalyticsService.parseHist("[1, 2, 3]")).containsExactly(1L, 2L, 3L);
        assertThat(AnalyticsService.parseHist("[]")).isEmpty();
    }

    @Test
    void csvEscapingNeutralizesFormulas() {
        assertThat(AnalyticsService.csv("=HYPERLINK(\"x\")")).isEqualTo("\"'=HYPERLINK(\"\"x\"\")\"");
        assertThat(AnalyticsService.csv("plain")).isEqualTo("\"plain\"");
    }

    @Test
    void rangeIsClampedToRetention() {
        var r = AnalyticsService.range("90d", null, null, 7);
        assertThat(Duration.between(r.from(), r.to()).toDays()).isLessThanOrEqualTo(7);
        assertThat(r.to()).isBeforeOrEqualTo(Instant.now());
    }

    @Test
    void bucketSizeScalesWithRange() {
        assertThat(AnalyticsService.bucketFor(Duration.ofHours(1))).isEqualTo(Duration.ofMinutes(1));
        assertThat(AnalyticsService.bucketFor(Duration.ofDays(7))).isEqualTo(Duration.ofHours(1));
        assertThat(AnalyticsService.bucketFor(Duration.ofDays(90))).isEqualTo(Duration.ofDays(1));
    }
}
