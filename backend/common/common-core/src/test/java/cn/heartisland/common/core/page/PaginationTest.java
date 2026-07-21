package cn.heartisland.common.core.page;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaginationTest {

    @Test
    void calculatesOffsetAndPageMetadata() {
        PageRequest request = new PageRequest(3, 20, List.of(new SortSpec("createdAt", SortDirection.DESC)));
        PageResponse<String> response = PageResponse.of(List.of("item"), request, 45);

        assertThat(request.offset()).isEqualTo(40);
        assertThat(response.totalPages()).isEqualTo(3);
        assertThat(response.hasNext()).isFalse();
    }

    @Test
    void preventsUnboundedPagesAndUnapprovedSortFields() {
        assertThatThrownBy(() -> new PageRequest(1, 101, List.of()))
                .isInstanceOf(IllegalArgumentException.class);

        SortSpec sort = new SortSpec("passwordHash", SortDirection.ASC);
        assertThatThrownBy(() -> sort.allowOnly(Set.of("createdAt", "updatedAt")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
