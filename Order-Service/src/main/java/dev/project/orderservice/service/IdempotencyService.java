package dev.project.orderservice.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Slf4j
@Service
@RequiredArgsConstructor
public class IdempotencyService {

    private final StringRedisTemplate redisTemplate;
    private static final String KEY_PREFIX = "order:idempotency:";

    /**
     * Attempts to acquire an idempotency lock for the given key.
     * Uses Redis SETNX (SET if Not eXists) with a TTL to prevent duplicate requests.
     */
    public boolean acquireLock(String key, Duration ttl) {
        if (key == null || key.isBlank()) {
            return true; // No key provided; proceed normally
        }

        String redisKey = KEY_PREFIX + key.trim();
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(redisKey, "PROCESSING", ttl);
        boolean success = Boolean.TRUE.equals(acquired);

        if (!success) {
            log.warn("Duplicate request detected for idempotency key: {}", key);
        }
        return success;
    }

    /**
     * Releases the lock in case of transient errors so the client may retry.
     */
    public void releaseLock(String key) {
        if (key != null && !key.isBlank()) {
            redisTemplate.delete(KEY_PREFIX + key.trim());
            log.debug("Released idempotency lock for key: {}", key);
        }
    }
}

