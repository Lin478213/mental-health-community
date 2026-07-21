package cn.heartisland.common.core.page;

import java.util.List;

public record PageRequest(int page, int size, List<SortSpec> sorts) {
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    public PageRequest {
        if (page < 1) {
            throw new IllegalArgumentException("page must be at least 1");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_SIZE);
        }
        sorts = sorts == null ? List.of() : List.copyOf(sorts);
    }

    public static PageRequest firstPage() {
        return new PageRequest(1, DEFAULT_SIZE, List.of());
    }

    public long offset() {
        return (long) (page - 1) * size;
    }
}
