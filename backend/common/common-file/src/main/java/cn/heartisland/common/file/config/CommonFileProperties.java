package cn.heartisland.common.file.config;

import cn.heartisland.common.file.entity.FilePurpose;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

@Validated
@ConfigurationProperties(prefix = "heart-island.file")
public class CommonFileProperties {

    @NotNull
    private Path storageRoot = Path.of("./data/storage");

    @NotNull
    private Duration pendingTtl = Duration.ofHours(24);

    @Valid
    private final Map<FilePurpose, PurposePolicy> purposes = new EnumMap<>(FilePurpose.class);

    public CommonFileProperties() {
        purposes.put(FilePurpose.POST_IMAGE, PurposePolicy.images(DataSize.ofMegabytes(10), 9, false));
        purposes.put(FilePurpose.AVATAR, PurposePolicy.images(DataSize.ofMegabytes(5), 1, false));
        PurposePolicy credential = new PurposePolicy();
        credential.setMaxSize(DataSize.ofMegabytes(20));
        credential.setMaxCount(10);
        credential.getExtensions().addAll(Set.of("jpg", "jpeg", "png", "webp", "pdf"));
        credential.getMimeTypes().addAll(Set.of("image/jpeg", "image/png", "image/webp", "application/pdf"));
        credential.setEncryptedRequired(true);
        purposes.put(FilePurpose.COUNSELOR_CREDENTIAL, credential);
    }

    public Path getStorageRoot() {
        return storageRoot;
    }

    public void setStorageRoot(Path storageRoot) {
        this.storageRoot = storageRoot;
    }

    public Duration getPendingTtl() {
        return pendingTtl;
    }

    public void setPendingTtl(Duration pendingTtl) {
        this.pendingTtl = pendingTtl;
    }

    public Map<FilePurpose, PurposePolicy> getPurposes() {
        return purposes;
    }

    public PurposePolicy policy(FilePurpose purpose) {
        PurposePolicy policy = purposes.get(purpose);
        if (policy == null) {
            throw new IllegalArgumentException("missing file policy for " + purpose);
        }
        return policy;
    }

    public static class PurposePolicy {
        @NotNull
        private DataSize maxSize = DataSize.ofMegabytes(10);
        @Positive
        private int maxCount = 1;
        private boolean encryptedRequired;
        private final Set<String> extensions = new LinkedHashSet<>();
        private final Set<String> mimeTypes = new LinkedHashSet<>();

        static PurposePolicy images(DataSize maxSize, int maxCount, boolean encryptedRequired) {
            PurposePolicy policy = new PurposePolicy();
            policy.setMaxSize(maxSize);
            policy.setMaxCount(maxCount);
            policy.setEncryptedRequired(encryptedRequired);
            policy.getExtensions().addAll(Set.of("jpg", "jpeg", "png", "webp"));
            policy.getMimeTypes().addAll(Set.of("image/jpeg", "image/png", "image/webp"));
            return policy;
        }

        public DataSize getMaxSize() {
            return maxSize;
        }

        public void setMaxSize(DataSize maxSize) {
            this.maxSize = maxSize;
        }

        public int getMaxCount() {
            return maxCount;
        }

        public void setMaxCount(int maxCount) {
            this.maxCount = maxCount;
        }

        public boolean isEncryptedRequired() {
            return encryptedRequired;
        }

        public void setEncryptedRequired(boolean encryptedRequired) {
            this.encryptedRequired = encryptedRequired;
        }

        public Set<String> getExtensions() {
            return extensions;
        }

        public Set<String> getMimeTypes() {
            return mimeTypes;
        }
    }
}
