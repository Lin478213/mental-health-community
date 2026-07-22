package cn.heartisland.common.file.validation;

import java.util.Optional;

public final class FileTypeDetector {

    private FileTypeDetector() {
    }

    public static Optional<FileType> detect(byte[] content) {
        if (content == null || content.length < 4) {
            return Optional.empty();
        }
        if ((content[0] & 0xFF) == 0xFF && (content[1] & 0xFF) == 0xD8 && (content[2] & 0xFF) == 0xFF) {
            return Optional.of(new FileType("jpg", "image/jpeg"));
        }
        if (content.length >= 8
                && (content[0] & 0xFF) == 0x89 && content[1] == 0x50 && content[2] == 0x4E && content[3] == 0x47
                && content[4] == 0x0D && content[5] == 0x0A && content[6] == 0x1A && content[7] == 0x0A) {
            return Optional.of(new FileType("png", "image/png"));
        }
        if (content.length >= 12
                && content[0] == 'R' && content[1] == 'I' && content[2] == 'F' && content[3] == 'F'
                && content[8] == 'W' && content[9] == 'E' && content[10] == 'B' && content[11] == 'P') {
            return Optional.of(new FileType("webp", "image/webp"));
        }
        if (content[0] == '%' && content[1] == 'P' && content[2] == 'D' && content[3] == 'F') {
            return Optional.of(new FileType("pdf", "application/pdf"));
        }
        return Optional.empty();
    }
}
