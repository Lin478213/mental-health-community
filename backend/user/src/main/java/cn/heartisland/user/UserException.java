package cn.heartisland.user;

import cn.heartisland.common.web.error.BusinessException;

public class UserException extends BusinessException {
    public UserException(UserErrorCode errorCode, String detail) {
        super(errorCode, detail);
    }
}
