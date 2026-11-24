package dev.pulse.worker;

public record CheckOutcome(boolean successful, Integer responseTimeMs, Integer httpStatusCode, Integer dnsTimeMs,
                           Integer connectionTimeMs, Integer tlsTimeMs, Integer ttfbMs, Long responseSizeBytes,
                           ErrorType errorType, String errorMessage) {

    public static CheckOutcome failure(ErrorType type, String message, Integer responseTimeMs) {
        return new CheckOutcome(false, responseTimeMs, null, null, null, null, null, null, type, sanitize(message));
    }

    static String sanitize(String msg) {
        if (msg == null) return null;
        String s = msg.replaceAll("[\\r\\n\\t]+", " ").replaceAll("(?i)(authorization|token|key|secret|password)=[^&\\s]+", "$1=[redacted]");
        return s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }
}
