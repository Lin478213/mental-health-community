package cn.heartisland.common.file.storage;

import cn.heartisland.common.file.FileErrorCode;
import cn.heartisland.common.file.FileException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public class LocalFileStorage {

    private final Path root;

    public LocalFileStorage(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public void write(String storageKey, byte[] content) {
        Path target = resolve(storageKey);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, content);
        } catch (IOException e) {
            throw new FileException(FileErrorCode.FILE_STORAGE_FAILED, "write failed", e);
        }
    }

    public byte[] read(String storageKey) {
        Path target = resolve(storageKey);
        try {
            if (!Files.isRegularFile(target)) {
                throw new FileException(FileErrorCode.FILE_NOT_FOUND, "physical file missing");
            }
            return Files.readAllBytes(target);
        } catch (FileException e) {
            throw e;
        } catch (IOException e) {
            throw new FileException(FileErrorCode.FILE_STORAGE_FAILED, "read failed", e);
        }
    }

    public void move(String sourceKey, String targetKey) {
        Path source = resolve(sourceKey);
        Path target = resolve(targetKey);
        try {
            Files.createDirectories(target.getParent());
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicFailed) {
            try {
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw new FileException(FileErrorCode.FILE_STORAGE_FAILED, "move failed", e);
            }
        }
    }

    public void deleteIfExists(String storageKey) {
        try {
            Files.deleteIfExists(resolve(storageKey));
        } catch (IOException e) {
            throw new FileException(FileErrorCode.FILE_STORAGE_FAILED, "delete failed", e);
        }
    }

    Path resolve(String storageKey) {
        if (storageKey == null || storageKey.isBlank() || storageKey.startsWith("/")
                || storageKey.startsWith("\\") || storageKey.contains("..")) {
            throw new FileException(FileErrorCode.FILE_ACCESS_DENIED, "invalid storage key");
        }
        Path resolved = root.resolve(storageKey.replace('\\', '/')).normalize();
        if (!resolved.startsWith(root)) {
            throw new FileException(FileErrorCode.FILE_ACCESS_DENIED, "storage key escapes root");
        }
        return resolved;
    }
}
