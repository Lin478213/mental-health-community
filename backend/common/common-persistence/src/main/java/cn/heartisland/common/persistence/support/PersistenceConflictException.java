package cn.heartisland.common.persistence.support;

public class PersistenceConflictException extends RuntimeException {
    public PersistenceConflictException(String message) {
        super(message);
    }
}
