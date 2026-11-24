package dev.pulse.org;

public enum Role {
    VIEWER, DEVELOPER, ADMIN, OWNER;

    public boolean atLeast(Role other) {
        return this.ordinal() >= other.ordinal();
    }
}
