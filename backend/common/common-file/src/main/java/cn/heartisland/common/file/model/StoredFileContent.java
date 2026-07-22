package cn.heartisland.common.file.model;

public record StoredFileContent(StoredFile metadata, byte[] content) {
    public StoredFileContent {
        content = content.clone();
    }

    @Override
    public byte[] content() {
        return content.clone();
    }
}
