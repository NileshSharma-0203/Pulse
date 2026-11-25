package dev.pulse.faultlens;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * FaultLens v1 (EXPERIMENTAL): deterministic, rule-based diagnosis of one monitor's recent checks.
 * It does not use machine learning and does not guess: every finding states the counts behind it.
 *
 * Rules:
 *  1. Failure location - failed checks are grouped by the phase their error type belongs to
 *     (DNS, connection, TLS, server, response content, configuration, heartbeat). The largest group
 *     becomes the primary finding when it holds at least half of the failures.
 *  2. Latency regression - for DNS, connect, TLS and time-to-first-byte, the median of the recent
 *     window is compared with the median of the older baseline window; a phase is flagged when it is
 *     at least 2x the baseline and at least 50 ms slower.
 *  3. Intermittency - failures interleaved with successes (several up/down flips) are reported as
 *     intermittent rather than as an outage.
 * Confidence reflects sample size only: HIGH >= 20 supporting samples, MEDIUM >= 5, otherwise LOW.
 */
public final class FaultLens {
    private FaultLens() {}

    public enum Phase { DNS, CONNECTION, TLS, SERVER, RESPONSE, CONFIGURATION, HEARTBEAT, UNKNOWN }

    public enum Confidence { LOW, MEDIUM, HIGH }

    /** One check, oldest-first or newest-first: the analyzer sorts by time itself. */
    public record Sample(Instant at, boolean ok, String errorType, Integer httpStatus,
                         Integer dnsMs, Integer connectMs, Integer tlsMs, Integer ttfbMs) {}

    public record Finding(String kind, Phase phase, String title, String detail, Confidence confidence,
                          Map<String, Object> evidence) {}

    public record Report(boolean experimental, Instant from, Instant to, int checks, int failures,
                         List<Finding> findings, String method) {}

    static final Duration RECENT = Duration.ofHours(1);
    static final double REGRESSION_FACTOR = 2.0;
    static final int REGRESSION_MIN_DELTA_MS = 50;
    static final int MIN_PHASE_SAMPLES = 5;

    private record Duration(long millis) {
        static Duration ofHours(long h) { return new Duration(h * 3_600_000L); }
    }

    public static Phase phaseOf(String errorType) {
        if (errorType == null) return Phase.UNKNOWN;
        return switch (errorType) {
            case "DNS_FAILURE" -> Phase.DNS;
            case "CONNECTION_REFUSED", "CONNECTION_TIMEOUT", "NETWORK_ERROR" -> Phase.CONNECTION;
            case "TLS_ERROR", "CERTIFICATE_EXPIRING" -> Phase.TLS;
            case "HTTP_SERVER_ERROR", "REQUEST_TIMEOUT" -> Phase.SERVER;
            case "HTTP_CLIENT_ERROR", "UNEXPECTED_STATUS", "UNEXPECTED_CONTENT", "INVALID_RESPONSE_FORMAT" -> Phase.RESPONSE;
            case "BLOCKED_DESTINATION", "TOO_MANY_REDIRECTS" -> Phase.CONFIGURATION;
            case "HEARTBEAT_MISSED" -> Phase.HEARTBEAT;
            default -> Phase.UNKNOWN;
        };
    }

    private static final Map<Phase, String[]> TEXT = Map.of(
            Phase.DNS, new String[]{"Failures happen at DNS resolution", "The hostname could not be resolved. Check the DNS records, the registrar and the authoritative name servers."},
            Phase.CONNECTION, new String[]{"Failures happen while connecting", "TCP connections are refused or time out: the host, port, firewall or load balancer is not accepting connections."},
            Phase.TLS, new String[]{"Failures happen in the TLS handshake", "Certificate or handshake problems: expired, mismatched or incomplete certificate chain, or an unsupported protocol."},
            Phase.SERVER, new String[]{"The server answers with errors or too slowly", "Connections succeed but the application returns 5xx responses or does not respond within the timeout."},
            Phase.RESPONSE, new String[]{"Responses do not match the expectations", "The endpoint answers, but with an unexpected status code, body or format. A deploy or a changed contract is the usual cause."},
            Phase.CONFIGURATION, new String[]{"The monitor's configuration blocks the check", "The destination is blocked by the network policy or redirects too many times."},
            Phase.HEARTBEAT, new String[]{"Heartbeats are not arriving", "The job that should ping this monitor did not run, or cannot reach Pulse."},
            Phase.UNKNOWN, new String[]{"Failures without a recognised cause", "The error type could not be attributed to a phase."});

    public static Report analyze(List<Sample> input) {
        List<Sample> s = new ArrayList<>(input);
        s.sort(Comparator.comparing(Sample::at));
        List<Finding> findings = new ArrayList<>();
        if (s.isEmpty()) {
            return new Report(true, null, null, 0, 0, List.of(), method());
        }
        Instant to = s.get(s.size() - 1).at();
        List<Sample> failed = s.stream().filter(x -> !x.ok()).toList();

        // 1. failure location
        if (!failed.isEmpty()) {
            Map<Phase, Integer> byPhase = new EnumMap<>(Phase.class);
            failed.forEach(f -> byPhase.merge(phaseOf(f.errorType()), 1, Integer::sum));
            var top = byPhase.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow();
            Map<String, Integer> statuses = new LinkedHashMap<>();
            failed.stream().filter(f -> phaseOf(f.errorType()) == top.getKey() && f.httpStatus() != null)
                    .forEach(f -> statuses.merge(String.valueOf(f.httpStatus()), 1, Integer::sum));
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("failures", failed.size());
            ev.put("failuresByPhase", byPhase);
            if (!statuses.isEmpty()) ev.put("httpStatuses", statuses);
            ev.put("lastFailureAt", failed.get(failed.size() - 1).at());
            if (top.getValue() * 2 >= failed.size()) {
                String[] t = TEXT.get(top.getKey());
                findings.add(new Finding("FAILURE_LOCATION", top.getKey(), t[0], t[1], confidence(top.getValue()), ev));
            } else {
                findings.add(new Finding("MIXED_FAILURES", Phase.UNKNOWN, "Failures are spread over several phases",
                        "No single phase accounts for half of the failures; look at the per-phase counts.", confidence(failed.size()), ev));
            }
        }

        // 3. intermittency
        int flips = 0;
        for (int i = 1; i < s.size(); i++) if (s.get(i).ok() != s.get(i - 1).ok()) flips++;
        if (!failed.isEmpty() && failed.size() < s.size() && flips >= 4) {
            findings.add(new Finding("INTERMITTENT", Phase.UNKNOWN, "The failures are intermittent",
                    "Checks alternate between success and failure (" + flips + " changes), which points to a flaky dependency, "
                            + "an overloaded instance behind a load balancer, or rate limiting rather than a full outage.",
                    confidence(failed.size()), Map.of("stateChanges", flips, "failures", failed.size(), "checks", s.size())));
        }

        // 2. latency regression (successful checks only)
        Instant cut = to.minusMillis(RECENT.millis());
        List<Sample> ok = s.stream().filter(Sample::ok).toList();
        List<Sample> recent = ok.stream().filter(x -> x.at().isAfter(cut)).toList();
        List<Sample> base = ok.stream().filter(x -> !x.at().isAfter(cut)).toList();
        regression(findings, "DNS", Phase.DNS, recent, base, Sample::dnsMs);
        regression(findings, "connect", Phase.CONNECTION, recent, base, Sample::connectMs);
        regression(findings, "TLS handshake", Phase.TLS, recent, base, Sample::tlsMs);
        regression(findings, "time to first byte", Phase.SERVER, recent, base, Sample::ttfbMs);

        return new Report(true, s.get(0).at(), to, s.size(), failed.size(), findings, method());
    }

    private static void regression(List<Finding> out, String label, Phase phase, List<Sample> recent, List<Sample> base,
                                   java.util.function.Function<Sample, Integer> f) {
        int[] r = recent.stream().map(f).filter(java.util.Objects::nonNull).mapToInt(Integer::intValue).toArray();
        int[] b = base.stream().map(f).filter(java.util.Objects::nonNull).mapToInt(Integer::intValue).toArray();
        if (r.length < MIN_PHASE_SAMPLES || b.length < MIN_PHASE_SAMPLES) return;
        double mr = median(r), mb = median(b);
        if (mr >= mb * REGRESSION_FACTOR && mr - mb >= REGRESSION_MIN_DELTA_MS) {
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("recentMedianMs", Math.round(mr));
            ev.put("baselineMedianMs", Math.round(mb));
            ev.put("recentSamples", r.length);
            ev.put("baselineSamples", b.length);
            out.add(new Finding("LATENCY_REGRESSION", phase, capitalize(label) + " is slower than usual",
                    "Over the last hour the median " + label + " time is " + Math.round(mr) + " ms against " + Math.round(mb)
                            + " ms before (" + String.format(java.util.Locale.ROOT, "%.1f", mr / Math.max(mb, 1)) + "x).",
                    confidence(Math.min(r.length, b.length)), ev));
        }
    }

    static double median(int[] v) {
        int[] c = v.clone();
        Arrays.sort(c);
        int n = c.length;
        return n % 2 == 1 ? c[n / 2] : (c[n / 2 - 1] + c[n / 2]) / 2.0;
    }

    static Confidence confidence(int n) {
        return n >= 20 ? Confidence.HIGH : n >= 5 ? Confidence.MEDIUM : Confidence.LOW;
    }

    private static String capitalize(String s) {
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String method() {
        return "Rule-based (no machine learning): failures grouped by error phase; latency phases compared "
                + "between the last hour and the rest of the window (flagged at >= 2x and >= 50 ms); "
                + "intermittency from success/failure alternation. Confidence reflects sample size only.";
    }
}
