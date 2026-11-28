package com.hotel.management.controller;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Small local guard for the legacy-password migration endpoint. Firebase already protects the
 * normal browser sign-in flow, while this endpoint temporarily checks the old Supabase password.
 */
@Component
public class AuthAttemptRateLimiter {
    private static final int MAX_FAILURES = 5;
    private static final Duration WINDOW = Duration.ofMinutes(15);
    private static final int MAX_TRACKED_KEYS = 10_000;

    private final ConcurrentHashMap<String, AttemptState> attempts = new ConcurrentHashMap<>();

    public boolean isAllowed(String key) {
        Instant now = Instant.now();
        AttemptState state = attempts.get(key);
        if (state == null) {
            return true;
        }
        if (!now.isBefore(state.expiresAt())) {
            attempts.remove(key, state);
            return true;
        }
        return state.failures() < MAX_FAILURES;
    }

    public void recordFailure(String key) {
        Instant now = Instant.now();
        if (attempts.size() >= MAX_TRACKED_KEYS && !attempts.containsKey(key)) {
            attempts.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expiresAt()));
            if (attempts.size() >= MAX_TRACKED_KEYS) {
                return;
            }
        }
        attempts.compute(key, (ignored, previous) -> {
            int failures = previous == null || !now.isBefore(previous.expiresAt())
                ? 1 : previous.failures() + 1;
            return new AttemptState(failures, now.plus(WINDOW));
        });
    }

    public void recordSuccess(String key) {
        attempts.remove(key);
    }

    private record AttemptState(int failures, Instant expiresAt) {
    }
}
