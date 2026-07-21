package cn.heartisland.common.log.audit;
@FunctionalInterface public interface AuditWriter { void write(AuditEvent event); }
