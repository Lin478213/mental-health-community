package cn.heartisland.common.persistence.support;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AffectedRowsTest {
    @Test
    void acceptsExactlyOneChangedRow() {
        assertThatCode(() -> AffectedRows.requireExactlyOne(1, "accept appointment"))
                .doesNotThrowAnyException();
    }

    @Test
    void treatsZeroOrMultipleRowsAsAConflict() {
        assertThatThrownBy(() -> AffectedRows.requireExactlyOne(0, "accept appointment"))
                .isInstanceOf(PersistenceConflictException.class);
        assertThatThrownBy(() -> AffectedRows.requireExactlyOne(2, "accept appointment"))
                .isInstanceOf(PersistenceConflictException.class);
    }
}
