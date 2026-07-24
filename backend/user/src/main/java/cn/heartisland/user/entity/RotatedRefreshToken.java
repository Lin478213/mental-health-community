package cn.heartisland.user.entity;

import cn.heartisland.common.security.token.IssuedRefreshToken;
import cn.heartisland.user.entity.UserAccount;

public record RotatedRefreshToken(UserAccount user, IssuedRefreshToken token) {
}
