package cn.heartisland.user.service;

import java.time.Instant;

/** Deliberately short-lived transport object. Callers must not persist or log its password value. */
public record TemporaryPasswordResult(String temporaryPassword, Instant expiresAt) {
}
