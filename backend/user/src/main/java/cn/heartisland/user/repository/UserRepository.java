package cn.heartisland.user.repository;

import cn.heartisland.user.model.UserAccount;

import java.util.Optional;

public interface UserRepository {
    Optional<UserAccount> findById(long userId);
    Optional<UserAccount> findByEmail(String normalizedEmail);
    void insert(UserAccount account);
}
