package cn.heartisland.common.file.model;

import java.time.Instant;

public record StoredFile(
        Long id,
        Long ownerId,
        FilePurpose purpose,
        String storageKey,
        String originalName,
        String mimeType,
        long sizeBytes,
        String sha256,
        FileStatus status,
        boolean encrypted,
        String keyVersion,
        String contentAad,
        Instant createdAt,
        Instant updatedAt,
        String createdTraceId,
        String updatedTraceId
) {
}
