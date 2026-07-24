package cn.heartisland.user.entity;

public enum VolunteerApplicationStatus {
    PENDING,
    APPROVED,
    REJECTED,
    NEEDS_INFO;

    public boolean active() {
        return this == PENDING || this == NEEDS_INFO;
    }

    public boolean isFinal() {
        return this == APPROVED || this == REJECTED;
    }
}
