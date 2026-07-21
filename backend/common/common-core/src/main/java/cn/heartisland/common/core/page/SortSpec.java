package cn.heartisland.common.core.page;

import java.util.Objects;
import java.util.Set;

public record SortSpec(String field, SortDirection direction) {

    public SortSpec {
        if (field == null || !field.matches("[a-z][a-zA-Z0-9]*")) {
            throw new IllegalArgumentException("sort field must be a property name");
        }
        direction = Objects.requireNonNull(direction, "sort direction must not be null");
    }

    public SortSpec allowOnly(Set<String> allowedFields) {
        Objects.requireNonNull(allowedFields, "allowed fields must not be null");
        if (!allowedFields.contains(field)) {
            throw new IllegalArgumentException("sort field is not allowed: " + field);
        }
        return this;
    }
}
