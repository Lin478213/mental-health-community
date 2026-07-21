package cn.heartisland.common.log.audit;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public class TransactionalAuditService {
    private final AuditWriter writer;
    public TransactionalAuditService(AuditWriter writer) { this.writer = writer; }
    @Transactional public void writeWithBusinessTransaction(AuditEvent event) { writer.write(event); }
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void writeRejectedOperation(AuditEvent event) { writer.write(event); }
}
