package cn.heartisland.assessment.service;

import cn.heartisland.common.security.auth.AuthenticatedUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.TaskRejectedException;

public class AssessmentInterpretationDispatcher {
    private static final Logger log = LoggerFactory.getLogger(AssessmentInterpretationDispatcher.class);

    private final AssessmentService assessments;
    private final AsyncTaskExecutor executor;

    public AssessmentInterpretationDispatcher(AssessmentService assessments, AsyncTaskExecutor executor) {
        this.assessments = assessments;
        this.executor = executor;
    }

    public void dispatch(long resultId, AuthenticatedUser actor) {
        try {
            executor.execute(() -> interpret(resultId, actor));
        } catch (TaskRejectedException ex) {
            log.warn("Assessment interpretation queue is full; resultId={}", resultId);
        }
    }

    private void interpret(long resultId, AuthenticatedUser actor) {
        try {
            assessments.interpret(resultId, actor);
        } catch (RuntimeException ex) {
            log.warn("Assessment interpretation failed; resultId={}, errorType={}",
                    resultId, ex.getClass().getSimpleName());
        }
    }
}
