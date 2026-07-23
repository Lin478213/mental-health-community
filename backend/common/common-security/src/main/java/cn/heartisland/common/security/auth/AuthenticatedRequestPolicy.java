package cn.heartisland.common.security.auth;

import cn.heartisland.common.core.error.ErrorCode;
import cn.heartisland.common.security.AuthErrorCode;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Optional business-module policy evaluated for each authenticated HTTP request.
 *
 * <p>Security owns JWT parsing and live account snapshots, while a business module owns
 * restrictions derived from its account state. A policy can therefore constrain a live
 * principal without common-security depending on a domain module.
 */
@FunctionalInterface
public interface AuthenticatedRequestPolicy {
    boolean permits(AuthenticatedUser user, HttpServletRequest request);

    /** Error returned when this policy rejects an otherwise valid authenticated request. */
    default ErrorCode denialErrorCode() {
        return AuthErrorCode.ACCESS_DENIED;
    }
}
