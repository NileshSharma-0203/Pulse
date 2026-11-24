package dev.pulse.monitor;

public enum MonitorType {
    /** HTTP(S) request with status-code expectations. */
    HTTP,
    /** HTTP(S) + response body must (not) contain a keyword. */
    KEYWORD,
    /** HTTP(S) + JSON body assertions. */
    JSON,
    /** TCP port reachability. */
    TCP,
    /** DNS resolution of a hostname. */
    DNS,
    /** TLS certificate validity / days until expiry. */
    SSL,
    /** Passive: the monitored job pings Pulse; missing pings are failures. */
    HEARTBEAT
}
