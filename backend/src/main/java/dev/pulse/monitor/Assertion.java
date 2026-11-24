package dev.pulse.monitor;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A response assertion.
 * <ul>
 *   <li>BODY_CONTAINS / BODY_NOT_CONTAINS: {@code value} substring</li>
 *   <li>JSON_PATH_EQUALS / JSON_PATH_NOT_EQUALS: {@code path} like {@code $.data.status}, compared to {@code value}</li>
 *   <li>JSON_PATH_EXISTS: {@code path} must be present</li>
 *   <li>HEADER_CONTAINS: header {@code path} contains {@code value}</li>
 * </ul>
 */
public record Assertion(@NotNull Type type, @Size(max = 300) String path, @Size(max = 1000) String value) {
    public enum Type { BODY_CONTAINS, BODY_NOT_CONTAINS, JSON_PATH_EQUALS, JSON_PATH_NOT_EQUALS, JSON_PATH_EXISTS, HEADER_CONTAINS }
}
