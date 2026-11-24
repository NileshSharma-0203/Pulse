package dev.pulse.org;

import java.util.Set;

/** Subscription plans and the limits they enforce server-side. */
public enum Plan {
    FREE(5, 300, 7, 1, 3, false, Set.of("EMAIL")),
    PRO(50, 60, 90, 5, 5, true, Set.of("EMAIL", "SLACK", "DISCORD", "WEBHOOK")),
    TEAM(500, 30, 365, 20, 50, true, Set.of("EMAIL", "SLACK", "DISCORD", "WEBHOOK"));

    public final int maxMonitors;
    public final int minIntervalSeconds;
    public final int retentionDays;
    public final int maxStatusPages;
    public final int maxMembers;
    public final boolean apiAccess;
    public final Set<String> channelTypes;

    Plan(int maxMonitors, int minIntervalSeconds, int retentionDays, int maxStatusPages, int maxMembers,
         boolean apiAccess, Set<String> channelTypes) {
        this.maxMonitors = maxMonitors;
        this.minIntervalSeconds = minIntervalSeconds;
        this.retentionDays = retentionDays;
        this.maxStatusPages = maxStatusPages;
        this.maxMembers = maxMembers;
        this.apiAccess = apiAccess;
        this.channelTypes = channelTypes;
    }
}
