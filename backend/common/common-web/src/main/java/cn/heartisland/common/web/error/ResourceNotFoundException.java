package cn.heartisland.common.web.error;

import cn.heartisland.common.core.error.ErrorCode;
import cn.heartisland.common.core.error.CommonErrorCode;

/**
 * Thrown by handlers or services when a requested resource does not exist or has been
 * soft-deleted. Resolves to {@link CommonErrorCode#RESOURCE_NOT_FOUND} ({@code COMMON-404-001}).
 */
public class ResourceNotFoundException extends BusinessException {

    public ResourceNotFoundException(String detail) {
        super(CommonErrorCode.RESOURCE_NOT_FOUND, detail);
    }

    public ResourceNotFoundException(ErrorCode errorCode, String detail) {
        super(errorCode, detail);
    }
}