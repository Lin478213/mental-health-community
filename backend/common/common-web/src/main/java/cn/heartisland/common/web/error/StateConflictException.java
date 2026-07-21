package cn.heartisland.common.web.error;

import cn.heartisland.common.core.error.ErrorCode;
import cn.heartisland.common.core.error.CommonErrorCode;

/**
 * Thrown when a state transition is rejected because the current aggregate state does not
 * permit the requested action (e.g. cancelling an already completed appointment). Maps to
 * {@link CommonErrorCode#STATE_CONFLICT} ({@code COMMON-409-001}); business modules with
 * more specific codes (e.g. {@code APPOINTMENT-409-001}) can extend this class or throw
 * {@link BusinessException} directly with their own {@link ErrorCode}.
 */
public class StateConflictException extends BusinessException {

    public StateConflictException(String detail) {
        super(CommonErrorCode.STATE_CONFLICT, detail);
    }

    public StateConflictException(ErrorCode errorCode, String detail) {
        super(errorCode, detail);
    }
}