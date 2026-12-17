package az.fitnest.gateway.service;

import az.fitnest.gateway.configuration.RateLimitConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Flux;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RateLimiterTest {

    private static final String PARTNER_FORM = "/landing/v1/partner-applications";

    private final Map<String, Long> counters = new HashMap<>();
    private RateLimiter limiter;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ReactiveRedisTemplate<String, String> redis = mock(ReactiveRedisTemplate.class);
        // Counts like the script in Redis, without the time running out.
        when(redis.execute(any(RedisScript.class), anyList(), anyList())).thenAnswer(call -> Flux.defer(() -> {
            String key = ((List<String>) call.getArgument(1)).getFirst();
            long limit = Long.parseLong(((List<String>) call.getArgument(2)).getFirst());
            long count = counters.merge(key, 1L, Long::sum);
            return Flux.just(count <= limit ? count : -1L);
        }));
        limiter = new RateLimiter(redis, new RateLimitConfig());
    }

    @Test
    void oneVisitorIsStoppedAndTheNextOneIsNot() {
        for (int i = 0; i < 5; i++) {
            assertThat(send("203.0.113.7")).isPositive();
        }
        assertThat(send("203.0.113.7")).isEqualTo(-1);
        assertThat(send("203.0.113.8")).isPositive();
    }

    @Test
    void manyAddressesTogetherAreStoppedToo() {
        for (int i = 0; i < 100; i++) {
            assertThat(send("203.0.113." + i)).isPositive();
        }
        assertThat(send("203.0.113.200")).isEqualTo(-1);
    }

    @Test
    void anInternalAddressOnlyHasTheTotal() {
        for (int i = 0; i < 100; i++) {
            assertThat(send("10.30.0.4")).isPositive();
        }
        assertThat(send("10.30.0.4")).isEqualTo(-1);
    }

    private long send(String address) {
        return limiter.checkRateLimit(address, PARTNER_FORM, "POST").block();
    }
}
