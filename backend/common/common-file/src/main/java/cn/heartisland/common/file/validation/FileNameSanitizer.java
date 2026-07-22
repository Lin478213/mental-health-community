package cn.heartisland.common.file.validation;

public final class FileNameSanitizer {

    private FileNameSanitizer() {
    }

    public static String sanitizeOriginalName(String originalName) {
        String name = originalName == null ? "" : originalName.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[\\p{Cntrl}]", "").trim();
        name = name.replaceAll("[^A-Za-z0-9._ -]", "_");
        while (name.contains("..")) {
            name = name.replace("..", ".");
        }
        if (name.isBlank() || ".".equals(name)) {
            return "upload";
        }
        return name.length() > 255 ? name.substring(0, 255) : name;
    }

    public static String extensionOf(String originalName) {
        String sanitized = sanitizeOriginalName(originalName);
        int dot = sanitized.lastIndexOf('.');
        if (dot < 0 || dot == sanitized.length() - 1) {
            return "";
        }
        return sanitized.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
    }
}
