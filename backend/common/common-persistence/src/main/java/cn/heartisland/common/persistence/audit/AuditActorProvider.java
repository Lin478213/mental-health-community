package cn.heartisland.common.persistence.audit;

import java.util.OptionalLong;

@FunctionalInterface
public interface AuditActorProvider {
    long SYSTEM_ACTOR_ID = 0L;

    OptionalLong currentActorId();
}
