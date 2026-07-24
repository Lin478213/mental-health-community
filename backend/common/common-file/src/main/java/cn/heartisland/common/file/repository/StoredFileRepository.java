package cn.heartisland.common.file.repository;

import cn.heartisland.common.file.entity.FileStatus;
import cn.heartisland.common.file.entity.StoredFile;

import java.time.Instant;
import java.util.Optional;

public interface StoredFileRepository {

    StoredFile insertPending(NewStoredFile file);

    Optional<StoredFile> findById(long id);

    StoredFile activate(long id, String activeStorageKey);

    StoredFile markDeleted(long id);

    int deletePendingOlderThan(Instant cutoff);

    record NewStoredFile(
            long ownerId,
            String purpose,
            String storageKey,
            String originalName,
            String mimeType,
            long sizeBytes,
            String sha256,
            FileStatus status,
            boolean encrypted,
            String keyVersion,
            String contentAad
    ) {
    }
}
