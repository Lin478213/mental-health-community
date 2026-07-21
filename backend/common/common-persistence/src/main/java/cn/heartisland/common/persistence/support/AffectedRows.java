package cn.heartisland.common.persistence.support;

public final class AffectedRows {
    private AffectedRows() {
    }

    public static void requireExactlyOne(int affectedRows, String operation) {
        if (affectedRows != 1) {
            throw new PersistenceConflictException(operation + " expected one affected row but got " + affectedRows);
        }
    }
}
