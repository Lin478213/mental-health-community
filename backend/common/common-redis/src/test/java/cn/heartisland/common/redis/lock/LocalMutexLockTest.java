package cn.heartisland.common.redis.lock;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalMutexLockTest {

    @Test
    void enforcesExclusivityAndOwnerRelease() {
        LocalMutexLock lock = new LocalMutexLock(16);
        Optional<LockHandle> first = lock.tryLock("k", Duration.ofSeconds(30));
        assertThat(first).isPresent();
        try {
            assertThat(lock.tryLock("k", Duration.ofSeconds(30))).isEmpty();
            // A foreign owner cannot release this lock.
            lock.release(new LockHandle("k", "someone-else"));
            assertThat(lock.tryLock("k", Duration.ofSeconds(30))).as("foreign release must not drop").isEmpty();
        } finally {
            lock.release(first.get());
        }
        assertThat(lock.tryLock("k", Duration.ofSeconds(30))).isPresent();
    }

    @Test
    void renewUpdatesTtlForOwnerOnly() throws InterruptedException {
        LocalMutexLock lock = new LocalMutexLock(16);
        LockHandle handle = lock.tryLock("k", Duration.ofSeconds(1)).orElseThrow();
        assertThat(lock.renew(handle, Duration.ofSeconds(10))).isTrue();
        assertThat(lock.renew(new LockHandle("k", "intruder"), Duration.ofSeconds(20))).isFalse();
        lock.release(handle);
    }

    @Test
    void refusesNewLockWhenCapacityReached() {
        LocalMutexLock lock = new LocalMutexLock(1);
        assertThat(lock.tryLock("a", Duration.ofSeconds(30))).isPresent();
        assertThat(lock.tryLock("b", Duration.ofSeconds(30))).isEmpty();
    }

    @Test
    void rejectsBlankKeyAndBadTtl() {
        LocalMutexLock lock = new LocalMutexLock(1);
        assertThatThrownBy(() -> lock.tryLock("", Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> lock.tryLock("ok", Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
