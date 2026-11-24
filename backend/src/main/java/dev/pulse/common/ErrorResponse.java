package dev.pulse.common;

import java.time.Instant;
import java.util.Map;

/** Uniform error envelope for every non-2xx response. */
public record ErrorResponse(String code, String message, String requestId, Instant timestamp,
                            Map<String, String> fieldErrors) {}
