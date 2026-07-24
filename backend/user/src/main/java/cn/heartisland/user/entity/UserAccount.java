package cn.heartisland.user.entity;

import java.time.Instant;
import java.util.Set;

public record UserAccount(
        long id,
        String email,
        String passwordHash,
        String nickname,
        Long avatarFileId,
        String bio,
        AccountStatus status,
        long tokenVersion,
        boolean mustChangePassword,
        Instant lastLoginAt,
        Set<String> roles
) {
    public UserAccount {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }

    public boolean enabled() {
        return status == AccountStatus.ACTIVE;
    }
}
