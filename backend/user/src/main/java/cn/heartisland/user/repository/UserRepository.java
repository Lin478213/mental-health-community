package cn.heartisland.user.repository;

import cn.heartisland.user.entity.UserAccount;

import java.util.Optional;
import java.util.OptionalLong;
import java.time.Instant;

public interface UserRepository {
    Optional<UserAccount> findById(long userId);
    Optional<UserAccount> findByEmail(String normalizedEmail);
    void insert(UserAccount account);
    void updateProfile(long userId, String nickname, Long avatarFileId, String bio);
    void updatePassword(long userId, String passwordHash);
    void resetPassword(long userId, String passwordHash, long resetId, long resetBy, String reason, Instant expiresAt);
    void recordTemporaryPasswordReset(long userId, long passwordVersion, Long resetBy, String reason, Instant expiresAt, long resetId);
    boolean temporaryPasswordActive(long userId, long passwordVersion);
    OptionalLong findSuperAdminIdForUpdate();
    void grantRole(long userId, String roleCode, Long grantedBy);
    void grantRoleIfAbsent(long userId, String roleCode, Long grantedBy);
}
