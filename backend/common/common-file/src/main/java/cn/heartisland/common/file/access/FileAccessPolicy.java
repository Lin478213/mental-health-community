package cn.heartisland.common.file.access;

import cn.heartisland.common.file.entity.StoredFile;

public interface FileAccessPolicy {

    boolean canRead(long actorId, StoredFile file);

    static FileAccessPolicy ownerOnly() {
        return (actorId, file) -> actorId == file.ownerId();
    }
}
