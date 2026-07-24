package cn.heartisland.user.service;

import cn.heartisland.user.entity.UserAccount;

import java.time.Duration;

public record AuthenticationResult(UserAccount user, String accessToken, Duration expiresIn) {
}
