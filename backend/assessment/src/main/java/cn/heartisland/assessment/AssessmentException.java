package cn.heartisland.assessment;

import cn.heartisland.common.web.error.BusinessException;

public class AssessmentException extends BusinessException {
    public AssessmentException(AssessmentErrorCode errorCode, String detail) {
        super(errorCode, detail);
    }
}
