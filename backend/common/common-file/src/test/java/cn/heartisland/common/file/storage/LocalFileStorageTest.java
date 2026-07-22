package cn.heartisland.common.file.storage;

import cn.heartisland.common.file.FileErrorCode;
import cn.heartisland.common.file.FileException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalFileStorageTest {

    @TempDir
    Path root;

    @Test
    void writesReadsMovesAndDeletesRelativeKeys() {
        LocalFileStorage storage = new LocalFileStorage(root);
        storage.write("tmp/post_image/a.png", "hello".getBytes(StandardCharsets.UTF_8));

        assertThat(storage.read("tmp/post_image/a.png")).isEqualTo("hello".getBytes(StandardCharsets.UTF_8));

        storage.move("tmp/post_image/a.png", "post_image/1/a.png");
        assertThat(storage.read("post_image/1/a.png")).isEqualTo("hello".getBytes(StandardCharsets.UTF_8));

        storage.deleteIfExists("post_image/1/a.png");
        assertThatThrownBy(() -> storage.read("post_image/1/a.png"))
                .isInstanceOf(FileException.class)
                .extracting("errorCode")
                .isEqualTo(FileErrorCode.FILE_NOT_FOUND);
    }

    @Test
    void rejectsAbsoluteAndTraversalKeys() {
        LocalFileStorage storage = new LocalFileStorage(root);
        assertThatThrownBy(() -> storage.write("../escape.txt", new byte[]{1}))
                .isInstanceOf(FileException.class)
                .extracting("errorCode")
                .isEqualTo(FileErrorCode.FILE_ACCESS_DENIED);
        assertThatThrownBy(() -> storage.read("C:/Windows/win.ini"))
                .isInstanceOf(FileException.class)
                .extracting("errorCode")
                .isEqualTo(FileErrorCode.FILE_ACCESS_DENIED);
    }
}
