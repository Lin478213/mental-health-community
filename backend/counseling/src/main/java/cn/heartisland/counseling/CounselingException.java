package cn.heartisland.counseling;

import cn.heartisland.common.core.error.ErrorCode;
import cn.heartisland.common.web.error.BusinessException;

public class CounselingException extends BusinessException {
    public CounselingException(ErrorCode errorCode, String detail) {
        super(errorCode, detail);
    }
}
