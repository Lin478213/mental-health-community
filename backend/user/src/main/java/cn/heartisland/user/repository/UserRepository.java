package cn.heartisland.user.repository;

import cn.heartisland.user.model.UserAccount;

import java.util.Optional;

public interface UserRepository {
    Optional<UserAccount> findById(long userId);
    Optional<UserAccount> findByEmail(String normalizedEmail);
    void insert(UserAccount account);
    void updateProfile(long userId, String nickname, Long avatarFileId, String bio);
    void updatePassword(long userId, String passwordHash);
}
