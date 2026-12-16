package az.fitnest.gateway.configuration;

import az.fitnest.gateway.security.LandingKeyValidator;
import az.fitnest.gateway.service.BlockManager;
import az.fitnest.gateway.service.JwtProcessor;
import az.fitnest.gateway.service.RateLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LandingV1FilterTest {

    private final RateLimiter rateLimiter = mock(RateLimiter.class);
    private final JwtProcessor jwtProcessor = mock(JwtProcessor.class);
    private final AuthFilterConfig config = new AuthFilterConfig();
    private final AtomicReference<HttpHeaders> forwarded = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        LandingKeyConfig key = new LandingKeyConfig();
        key.setApiKey("secret");
        ReflectionTestUtils.setField(config, "rateLimiter", rateLimiter);
        ReflectionTestUtils.setField(config, "jwtProcessor", jwtProcessor);
        ReflectionTestUtils.setField(config, "blockManager", mock(BlockManager.class));
        ReflectionTestUtils.setField(config, "landingKeyValidator", new LandingKeyValidator(key));
    }

    @Test
    void readingIsOpenUnlimitedAndAnonymous() {
        HttpStatus status = send(MockServerHttpRequest.get("/landing/v1/gyms?lang=en")
                .header("Authorization", "Bearer someone").header("Cookie", "accessToken=someone")
                .header("X-User-Id", "1").build());

        assertThat(status).isNull();
        assertThat(forwarded.get()).isNotNull();
        assertThat(forwarded.get().getFirst("Authorization")).isNull();
        assertThat(forwarded.get().getFirst("Cookie")).isNull();
        assertThat(forwarded.get().getFirst("X-User-Id")).isNull();
        assertThat(forwarded.get().getFirst("X-From-Gateway")).isEqualTo("1");
        verifyNoInteractions(rateLimiter, jwtProcessor);
    }

    @Test
    void aFormNeedsTheWebsiteKey() {
        assertThat(send(MockServerHttpRequest.post("/landing/v1/contact-messages").build()))
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(forwarded.get()).isNull();
    }

    @Test
    void aFormIsLimitedAndTheKeyStaysInTheGateway() {
        when(rateLimiter.checkRateLimit(any(), any(), any())).thenReturn(Mono.just(1L), Mono.just(-1L));
        assertThat(send(form())).isNull();
        assertThat(forwarded.get().getFirst(LandingKeyValidator.HEADER_NAME)).isNull();

        forwarded.set(null);
        assertThat(send(form())).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(forwarded.get()).isNull();
    }

    @Test
    void everyFormKeepsItsOwnLimit() {
        RateLimitConfig limits = new RateLimitConfig();
        assertThat(limits.getRateLimitKey("/landing/v1/bmi-requests", "POST")).isEqualTo("landing.bmi-requests.post");
        assertThat(limits.getDailyLimit("landing.bmi-requests.post")).isEqualTo(15);
        assertThat(limits.getRateLimitKey("/landing/v1/anything", "POST")).isEqualTo("landing.write");
    }

    private static MockServerHttpRequest form() {
        return MockServerHttpRequest.post("/landing/v1/contact-messages")
                .header(LandingKeyValidator.HEADER_NAME, "secret").build();
    }

    private HttpStatus send(MockServerHttpRequest request) {
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        config.authFilter().filter(exchange, passed -> {
            forwarded.set(passed.getRequest().getHeaders());
            return Mono.empty();
        }).block();
        return (HttpStatus) exchange.getResponse().getStatusCode();
    }
}
