package cn.heartisland.common.core.page;

import java.util.List;

public record PageResponse<T>(
        List<T> items,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public PageResponse {
        items = items == null ? List.of() : List.copyOf(items);
        if (page < 1 || size < 1 || totalElements < 0 || totalPages < 0) {
            throw new IllegalArgumentException("pagination metadata must not be negative");
        }
        int expectedPages = totalElements == 0 ? 0 : (int) Math.ceil((double) totalElements / size);
        if (totalPages != expectedPages) {
            throw new IllegalArgumentException("totalPages does not match totalElements and size");
        }
    }

    public static <T> PageResponse<T> of(List<T> items, PageRequest request, long totalElements) {
        int totalPages = totalElements == 0 ? 0 : (int) Math.ceil((double) totalElements / request.size());
        return new PageResponse<>(items, request.page(), request.size(), totalElements, totalPages);
    }

    public boolean hasNext() {
        return page < totalPages;
    }
}
