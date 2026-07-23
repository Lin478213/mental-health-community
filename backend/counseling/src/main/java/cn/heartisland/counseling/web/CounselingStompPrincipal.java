package cn.heartisland.counseling.web;

import cn.heartisland.common.security.auth.AuthenticatedUser;

import java.security.Principal;

public record CounselingStompPrincipal(AuthenticatedUser user) implements Principal {
    @Override
    public String getName() {
        return Long.toString(user.userId());
    }
}
