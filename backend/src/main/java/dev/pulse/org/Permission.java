package dev.pulse.org;

/**
 * Fine-grained permissions. Each has the minimum member role required and, optionally, the
 * API-key scope that grants it. A null scope means API keys can never perform the action.
 */
public enum Permission {
    ORG_READ(Role.VIEWER, "org:read"),
    ORG_MANAGE(Role.ADMIN, null),
    ORG_DELETE(Role.OWNER, null),
    MEMBERS_MANAGE(Role.ADMIN, null),
    MONITORS_READ(Role.VIEWER, "monitors:read"),
    MONITORS_WRITE(Role.DEVELOPER, "monitors:write"),
    INCIDENTS_READ(Role.VIEWER, "incidents:read"),
    INCIDENTS_WRITE(Role.DEVELOPER, "incidents:write"),
    ANALYTICS_READ(Role.VIEWER, "analytics:read"),
    INTEGRATIONS_READ(Role.VIEWER, null),
    INTEGRATIONS_MANAGE(Role.ADMIN, null),
    STATUS_PAGES_READ(Role.VIEWER, "status-pages:read"),
    STATUS_PAGES_MANAGE(Role.ADMIN, "status-pages:write"),
    MAINTENANCE_MANAGE(Role.DEVELOPER, "maintenance:write"),
    API_KEYS_MANAGE(Role.ADMIN, null),
    AUDIT_READ(Role.ADMIN, null);

    public final Role minRole;
    public final String apiKeyScope;

    Permission(Role minRole, String apiKeyScope) {
        this.minRole = minRole;
        this.apiKeyScope = apiKeyScope;
    }

    public static final java.util.Set<String> ALL_SCOPES = java.util.Arrays.stream(values())
            .map(p -> p.apiKeyScope).filter(java.util.Objects::nonNull)
            .collect(java.util.stream.Collectors.toCollection(java.util.TreeSet::new));
}
