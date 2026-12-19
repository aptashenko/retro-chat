package io.retrochat.auth;

import java.time.Instant;
import java.util.UUID;

public record GuestProfile(UUID id, String nickname, Instant lastSeenAt, Instant expiresAt) {}
