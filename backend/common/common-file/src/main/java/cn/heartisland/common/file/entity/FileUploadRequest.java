package cn.heartisland.common.file.entity;

import java.util.Objects;

public record FileUploadRequest(
        long ownerId,
        FilePurpose purpose,
        String originalName,
        String declaredMimeType,
        byte[] content
) {
    public FileUploadRequest {
        Objects.requireNonNull(purpose, "purpose must not be null");
        Objects.requireNonNull(originalName, "originalName must not be null");
        Objects.requireNonNull(declaredMimeType, "declaredMimeType must not be null");
        Objects.requireNonNull(content, "content must not be null");
        content = content.clone();
    }

    @Override
    public byte[] content() {
        return content.clone();
    }
}
