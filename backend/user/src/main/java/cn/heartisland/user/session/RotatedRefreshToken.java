package cn.heartisland.user.session;

import cn.heartisland.common.security.token.IssuedRefreshToken;
import cn.heartisland.user.model.UserAccount;

public record RotatedRefreshToken(UserAccount user, IssuedRefreshToken token) {
}
