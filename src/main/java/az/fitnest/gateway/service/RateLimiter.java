package az.fitnest.gateway.service;

import az.fitnest.gateway.configuration.RateLimitConfig;
import az.fitnest.gateway.util.RequestUtils;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;

@Component
public class RateLimiter {

    private static final RedisScript<Long> RATE_LIMIT_SCRIPT = RedisScript.of(
            "local key = KEYS[1] " +
                    "local limit = tonumber(ARGV[1]) " +
                    "local window = tonumber(ARGV[2]) " +
                    "local current = redis.call('INCR', key) " +
                    "if current == 1 then " +
                    "    redis.call('PEXPIRE', key, window) " +
                    "end " +
                    "if current <= limit then " +
                    "    return current " +
                    "else " +
                    "    return -1 " +
                    "end",
            Long.class
    );
    /** All visitors together may send this many times more forms than one, also when they hide behind many addresses. */
    private static final int FORM_TOTAL_FACTOR = 20;
    private static final Duration RATE_WINDOW = Duration.ofMinutes(1);
    private static final Duration DAILY_WINDOW = Duration.ofDays(1);
    private static final java.util.regex.Pattern ID_PATTERN = java.util.regex.Pattern.compile("/\\d+");
    private static final java.util.regex.Pattern UUID_PATTERN = java.util.regex.Pattern.compile("/[a-f0-9]{24}");
    private final ReactiveRedisTemplate<String, String> redisTemplate;
    private final RateLimitConfig rateLimitConfig;

    public RateLimiter(ReactiveRedisTemplate<String, String> redisTemplate, RateLimitConfig rateLimitConfig) {
        this.redisTemplate = redisTemplate;
        this.rateLimitConfig = rateLimitConfig;
    }

    public Mono<Long> checkRateLimit(String identifier, String rawPath, String method) {
        String path = RateLimitConfig.canonicalPath(rawPath);
        boolean isRead = "GET".equals(method);
        String key;
        String rateLimitKey = rateLimitConfig.getRateLimitKey(path, method);
        int limit = rateLimitConfig.getLimit(rateLimitKey);
        int dailyLimit = rateLimitConfig.getDailyLimit(rateLimitKey);
        if (dailyLimit > 0) {
            return checkForm(identifier, rateLimitKey, limit, dailyLimit);
        }

        if (isRead) {
            String category = rateLimitConfig.getReadCategory(path);
            key = "ratelimit:get:" + identifier + ":" + category;
        } else {
            String normalizedPath = normalizePathForRateLimit(path);
            key = "ratelimit:write:" + identifier + ":" + normalizedPath;
        }

        return execute(key, limit, RATE_WINDOW);
    }

    /** One visitor's limit first, so a visitor who is over it does not use up the total of everyone. */
    private Mono<Long> checkForm(String identifier, String form, int limit, int dailyLimit) {
        Mono<Long> total = checkMinuteAndDay("total:" + form, limit * FORM_TOTAL_FACTOR, dailyLimit * FORM_TOTAL_FACTOR);
        // An internal address is shared by many visitors, so it has no limit of its own.
        if (!identifier.startsWith("user:") && !RequestUtils.isBlockableAddress(identifier)) {
            return total;
        }
        return checkMinuteAndDay(identifier + ":" + form, limit, dailyLimit)
                .flatMap(result -> result == -1 ? Mono.just(-1L) : total);
    }

    private Mono<Long> checkMinuteAndDay(String name, int limit, int dailyLimit) {
        return execute("ratelimit:form:" + name, limit, RATE_WINDOW)
                .flatMap(result -> result == -1
                        ? Mono.just(-1L)
                        : execute("ratelimit:daily:" + name, dailyLimit, DAILY_WINDOW));
    }

    private Mono<Long> execute(String key, int limit, Duration window) {
        return redisTemplate.execute(RATE_LIMIT_SCRIPT, Collections.singletonList(key),
                        Arrays.asList(String.valueOf(limit), String.valueOf(window.toMillis())))
                .next()
                .defaultIfEmpty(0L);
    }

    private String normalizePathForRateLimit(String path) {
        if (path.startsWith("/api/v1/auth/")) {
            return path;
        }

        String normalized = ID_PATTERN.matcher(path).replaceAll("/*");
        return UUID_PATTERN.matcher(normalized).replaceAll("/*");
    }
}
