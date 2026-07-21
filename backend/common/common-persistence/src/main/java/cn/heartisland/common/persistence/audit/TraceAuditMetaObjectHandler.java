package cn.heartisland.common.persistence.audit;

import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;

import java.time.Clock;
import java.time.Instant;

public class TraceAuditMetaObjectHandler implements MetaObjectHandler {
    private final TraceContextView traceContext;
    private final AuditActorProvider actorProvider;
    private final Clock clock;

    public TraceAuditMetaObjectHandler(
            TraceContextView traceContext,
            AuditActorProvider actorProvider,
            Clock clock
    ) {
        this.traceContext = traceContext;
        this.actorProvider = actorProvider;
        this.clock = clock;
    }

    @Override
    public void insertFill(MetaObject metaObject) {
        Instant now = clock.instant();
        String traceId = currentTraceId().value();
        long actorId = actorProvider.currentActorId().orElse(AuditActorProvider.SYSTEM_ACTOR_ID);
        strictInsertFill(metaObject, "createdBy", Long.class, actorId);
        strictInsertFill(metaObject, "updatedBy", Long.class, actorId);
        strictInsertFill(metaObject, "createdAt", Instant.class, now);
        strictInsertFill(metaObject, "updatedAt", Instant.class, now);
        strictInsertFill(metaObject, "createdTraceId", String.class, traceId);
        strictInsertFill(metaObject, "updatedTraceId", String.class, traceId);
        strictInsertFill(metaObject, "deleted", Boolean.class, false);
        strictInsertFill(metaObject, "version", Long.class, 0L);
    }

    @Override
    public void updateFill(MetaObject metaObject) {
        setFieldValByName("updatedBy",
                actorProvider.currentActorId().orElse(AuditActorProvider.SYSTEM_ACTOR_ID), metaObject);
        setFieldValByName("updatedAt", clock.instant(), metaObject);
        setFieldValByName("updatedTraceId", currentTraceId().value(), metaObject);
    }

    private TraceId currentTraceId() {
        return traceContext.currentTraceId()
                .orElseThrow(() -> new IllegalStateException("database writes require an active trace context"));
    }
}
