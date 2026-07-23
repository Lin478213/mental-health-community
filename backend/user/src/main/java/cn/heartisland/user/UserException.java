package cn.heartisland.user;

import cn.heartisland.common.core.error.ErrorCode;
import cn.heartisland.common.web.error.BusinessException;

public class UserException extends BusinessException {
    public UserException(ErrorCode errorCode, String detail) {
        super(errorCode, detail);
    }
}
