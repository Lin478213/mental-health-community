package cn.heartisland.common.file.service;

import cn.heartisland.common.crypto.envelope.Aad;
import cn.heartisland.common.crypto.envelope.EnvelopeCryptoService;
import cn.heartisland.common.file.FileErrorCode;
import cn.heartisland.common.file.FileException;
import cn.heartisland.common.file.access.FileAccessPolicy;
import cn.heartisland.common.file.entity.FilePurpose;
import cn.heartisland.common.file.entity.FileStatus;
import cn.heartisland.common.file.entity.FileUploadRequest;
import cn.heartisland.common.file.entity.StoredFile;
import cn.heartisland.common.file.entity.StoredFileContent;
import cn.heartisland.common.file.repository.StoredFileRepository;
import cn.heartisland.common.file.storage.LocalFileStorage;
import cn.heartisland.common.file.validation.FileNameSanitizer;
import cn.heartisland.common.file.validation.FilePolicyValidator;
import cn.heartisland.common.file.validation.FileType;

import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

public class StoredFileService {

    private final FilePolicyValidator validator;
    private final LocalFileStorage storage;
    private final StoredFileRepository repository;
    private final EnvelopeCryptoService cryptoService;
    private final FileAccessPolicy accessPolicy;

    public StoredFileService(FilePolicyValidator validator, LocalFileStorage storage,
                             StoredFileRepository repository, EnvelopeCryptoService cryptoService,
                             FileAccessPolicy accessPolicy) {
        this.validator = validator;
        this.storage = storage;
        this.repository = repository;
        this.cryptoService = cryptoService;
        this.accessPolicy = accessPolicy;
    }

    public StoredFile uploadTemporary(FileUploadRequest request) {
        byte[] plaintext = request.content();
        FileType detected = validator.validate(
                request.purpose(), request.originalName(), request.declaredMimeType(), plaintext);
        String sanitizedName = FileNameSanitizer.sanitizeOriginalName(request.originalName());
        String storageKey = temporaryStorageKey(request.purpose(), detected.extension());
        boolean encrypted = validator.encryptedRequired(request.purpose());
        String contentAad = encrypted ? contentAad(request.ownerId(), request.purpose(), storageKey) : null;
        byte[] bytesToStore = plaintext;
        String keyVersion = null;
        if (encrypted) {
            var envelope = cryptoService.encrypt(plaintext,
                    new Aad("stored-file", request.ownerId(), contentAad));
            bytesToStore = cryptoService.packEnvelope(envelope);
            keyVersion = envelope.keyVersion();
        }
        storage.write(storageKey, bytesToStore);
        try {
            return repository.insertPending(new StoredFileRepository.NewStoredFile(
                    request.ownerId(), request.purpose().name(), storageKey, sanitizedName,
                    detected.mimeType(), plaintext.length, sha256(plaintext), FileStatus.PENDING,
                    encrypted, keyVersion, contentAad
            ));
        } catch (RuntimeException e) {
            storage.deleteIfExists(storageKey);
            throw e;
        }
    }

    public StoredFile activate(long fileId) {
        StoredFile pending = repository.findById(fileId)
                .orElseThrow(() -> new FileException(FileErrorCode.FILE_NOT_FOUND, "file not found"));
        if (pending.status() != FileStatus.PENDING) {
            throw new FileException(FileErrorCode.FILE_STATE_CONFLICT, "file is not pending");
        }
        String activeKey = activeStorageKey(pending);
        storage.move(pending.storageKey(), activeKey);
        return repository.activate(fileId, activeKey);
    }

    /** Activates a pending upload only when it belongs to the caller and requested purpose. */
    public StoredFile activateOwned(long fileId, long ownerId, FilePurpose purpose) {
        StoredFile pending = repository.findById(fileId)
                .orElseThrow(() -> new FileException(FileErrorCode.FILE_NOT_FOUND, "file not found"));
        if (pending.ownerId() != ownerId || pending.purpose() != purpose) {
            throw new FileException(FileErrorCode.FILE_ACCESS_DENIED, "file is not owned by actor");
        }
        return activate(fileId);
    }

    public StoredFileContent open(long fileId, long actorId) {
        StoredFile file = repository.findById(fileId)
                .orElseThrow(() -> new FileException(FileErrorCode.FILE_NOT_FOUND, "file not found"));
        if (file.status() != FileStatus.ACTIVE) {
            throw new FileException(FileErrorCode.FILE_STATE_CONFLICT, "file is not active");
        }
        if (!accessPolicy.canRead(actorId, file)) {
            throw new FileException(FileErrorCode.FILE_ACCESS_DENIED, "actor cannot read file");
        }
        byte[] content = storage.read(file.storageKey());
        if (file.encrypted()) {
            content = cryptoService.decryptPacked(content,
                    new Aad("stored-file", file.ownerId(), file.contentAad()));
        }
        return new StoredFileContent(file, content);
    }

    /** Verifies that a business workflow may attach this active file without exposing repository internals. */
    public StoredFile requireOwnedActive(long fileId, long ownerId, FilePurpose purpose) {
        StoredFile file = repository.findById(fileId)
                .orElseThrow(() -> new FileException(FileErrorCode.FILE_NOT_FOUND, "file not found"));
        if (file.ownerId() != ownerId || file.purpose() != purpose || file.status() != FileStatus.ACTIVE) {
            throw new FileException(FileErrorCode.FILE_ACCESS_DENIED, "file is not an active owned file");
        }
        return file;
    }

    public void validateCount(FilePurpose purpose, int count) {
        validator.validateCount(purpose, count);
    }

    private static String temporaryStorageKey(FilePurpose purpose, String extension) {
        return "tmp/" + purpose.name().toLowerCase(Locale.ROOT) + "/" + UUID.randomUUID() + "." + extension;
    }

    private static String activeStorageKey(StoredFile file) {
        String ext = FileNameSanitizer.extensionOf(file.storageKey());
        return file.purpose().name().toLowerCase(Locale.ROOT) + "/" + file.id() + "/" + UUID.randomUUID() + "." + ext;
    }

    private static String contentAad(long ownerId, FilePurpose purpose, String storageKey) {
        return "owner=" + ownerId + ";purpose=" + purpose + ";storageKey=" + storageKey;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
