package cn.heartisland.common.file.validation;

import cn.heartisland.common.file.FileErrorCode;
import cn.heartisland.common.file.FileException;
import cn.heartisland.common.file.config.CommonFileProperties;
import cn.heartisland.common.file.entity.FilePurpose;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FilePolicyValidatorTest {

    private final FilePolicyValidator validator = new FilePolicyValidator(new CommonFileProperties());

    @Test
    void acceptsPostImageWhenExtensionMimeAndSignatureMatch() {
        FileType type = validator.validate(FilePurpose.POST_IMAGE, "mood.png", "image/png", png());

        assertThat(type.mimeType()).isEqualTo("image/png");
        assertThat(type.extension()).isEqualTo("png");
    }

    @Test
    void rejectsSpoofedExtensionOrMime() {
        assertThatThrownBy(() -> validator.validate(FilePurpose.POST_IMAGE, "mood.png", "image/jpeg", png()))
                .isInstanceOf(FileException.class)
                .extracting("errorCode")
                .isEqualTo(FileErrorCode.FILE_TYPE_UNSUPPORTED);

        assertThatThrownBy(() -> validator.validate(FilePurpose.POST_IMAGE, "mood.jpg", "image/png", png()))
                .isInstanceOf(FileException.class)
                .extracting("errorCode")
                .isEqualTo(FileErrorCode.FILE_TYPE_UNSUPPORTED);
    }

    @Test
    void enforcesPostImageCountAndSize() {
        validator.validateCount(FilePurpose.POST_IMAGE, 9);

        assertThatThrownBy(() -> validator.validateCount(FilePurpose.POST_IMAGE, 10))
                .isInstanceOf(FileException.class)
                .extracting("errorCode")
                .isEqualTo(FileErrorCode.FILE_STATE_CONFLICT);

        byte[] tooLarge = new byte[(int) (new CommonFileProperties().policy(FilePurpose.POST_IMAGE).getMaxSize().toBytes() + 1)];
        System.arraycopy(png(), 0, tooLarge, 0, png().length);
        assertThatThrownBy(() -> validator.validate(FilePurpose.POST_IMAGE, "mood.png", "image/png", tooLarge))
                .isInstanceOf(FileException.class)
                .extracting("errorCode")
                .isEqualTo(FileErrorCode.FILE_TOO_LARGE);
    }

    @Test
    void sanitizesOriginalNameAndStripsPathTraversal() {
        assertThat(FileNameSanitizer.sanitizeOriginalName("..\\..\\secret?.png"))
                .isEqualTo("secret_.png");
        assertThat(FileNameSanitizer.sanitizeOriginalName("/tmp/avatar.png"))
                .isEqualTo("avatar.png");
    }

    static byte[] png() {
        return new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
    }
}
