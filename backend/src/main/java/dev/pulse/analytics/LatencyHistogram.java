package dev.pulse.analytics;

import java.util.Arrays;
import java.util.List;

/**
 * Fixed-bucket latency histogram. Stored with hourly rollups so percentiles over long ranges can
 * be re-derived by merging bucket counts — averaging per-hour percentiles would be wrong.
 * Bucket i counts values in (BOUNDS[i-1], BOUNDS[i]]; the last bucket is open-ended.
 */
public final class LatencyHistogram {
    public static final int[] BOUNDS = {25, 50, 75, 100, 150, 200, 300, 400, 500, 750, 1000, 1500, 2000, 3000, 5000, 10000, 30000};
    private final long[] counts = new long[BOUNDS.length + 1];

    public static int bucketOf(int ms) {
        for (int i = 0; i < BOUNDS.length; i++) if (ms <= BOUNDS[i]) return i;
        return BOUNDS.length;
    }

    public void add(int ms) {
        counts[bucketOf(ms)]++;
    }

    public void addBucket(int bucket, long n) {
        counts[Math.min(Math.max(bucket, 0), BOUNDS.length)] += n;
    }

    public void merge(List<? extends Number> other) {
        for (int i = 0; i < Math.min(other.size(), counts.length); i++) counts[i] += other.get(i).longValue();
    }

    public long total() {
        return Arrays.stream(counts).sum();
    }

    public List<Long> toList() {
        return Arrays.stream(counts).boxed().toList();
    }

    /** Percentile estimate with linear interpolation inside the bucket. */
    public Double percentile(double q) {
        long total = total();
        if (total == 0) return null;
        double rank = q * total;
        long seen = 0;
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] == 0) continue;
            if (seen + counts[i] >= rank) {
                double lo = i == 0 ? 0 : BOUNDS[i - 1];
                double hi = i < BOUNDS.length ? BOUNDS[i] : BOUNDS[BOUNDS.length - 1] * 2.0;
                double frac = (rank - seen) / counts[i];
                return lo + (hi - lo) * Math.min(1, Math.max(0, frac));
            }
            seen += counts[i];
        }
        return (double) BOUNDS[BOUNDS.length - 1];
    }

    public static String label(int bucket) {
        if (bucket == 0) return "≤" + BOUNDS[0] + "ms";
        if (bucket >= BOUNDS.length) return ">" + BOUNDS[BOUNDS.length - 1] + "ms";
        return BOUNDS[bucket - 1] + "–" + BOUNDS[bucket] + "ms";
    }
}
