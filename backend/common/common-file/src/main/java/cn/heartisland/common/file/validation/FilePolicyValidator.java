package cn.heartisland.common.file.validation;

import cn.heartisland.common.file.FileErrorCode;
import cn.heartisland.common.file.FileException;
import cn.heartisland.common.file.config.CommonFileProperties;
import cn.heartisland.common.file.entity.FilePurpose;

import java.util.Locale;

public class FilePolicyValidator {

    private final CommonFileProperties properties;

    public FilePolicyValidator(CommonFileProperties properties) {
        this.properties = properties;
    }

    public FileType validate(FilePurpose purpose, String originalName, String declaredMimeType, byte[] content) {
        CommonFileProperties.PurposePolicy policy = properties.policy(purpose);
        if (content == null || content.length == 0) {
            throw new FileException(FileErrorCode.FILE_TYPE_UNSUPPORTED, "empty file content");
        }
        if (content.length > policy.getMaxSize().toBytes()) {
            throw new FileException(FileErrorCode.FILE_TOO_LARGE, "file too large for " + purpose);
        }
        FileType detected = FileTypeDetector.detect(content)
                .orElseThrow(() -> new FileException(FileErrorCode.FILE_TYPE_UNSUPPORTED, "unknown file signature"));
        String declared = declaredMimeType.toLowerCase(Locale.ROOT);
        String ext = FileNameSanitizer.extensionOf(originalName);
        boolean extensionAllowed = policy.getExtensions().contains(ext);
        boolean mimeAllowed = policy.getMimeTypes().contains(declared)
                && policy.getMimeTypes().contains(detected.mimeType())
                && declared.equals(detected.mimeType());
        if (!extensionAllowed || !mimeAllowed || !extMatchesDetected(ext, detected.extension())) {
            throw new FileException(FileErrorCode.FILE_TYPE_UNSUPPORTED, "file type mismatch");
        }
        return detected;
    }

    public void validateCount(FilePurpose purpose, int count) {
        int max = properties.policy(purpose).getMaxCount();
        if (count < 0 || count > max) {
            throw new FileException(FileErrorCode.FILE_STATE_CONFLICT, "too many files for " + purpose);
        }
    }

    public boolean encryptedRequired(FilePurpose purpose) {
        return properties.policy(purpose).isEncryptedRequired();
    }

    private static boolean extMatchesDetected(String ext, String detectedExt) {
        if ("jpg".equals(detectedExt)) {
            return "jpg".equals(ext) || "jpeg".equals(ext);
        }
        return detectedExt.equals(ext);
    }
}
