package az.fitnest.gateway.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

@Component
public class JwtProcessor {

    private static final Logger log = LoggerFactory.getLogger(JwtProcessor.class);

    private final ReactiveRedisTemplate<String, String> redisTemplate;
    private final String sessionPrefix;
    @Value("${JWT_SECRET}")
    private String secretKey;
    private io.jsonwebtoken.JwtParser jwtParser;

    public JwtProcessor(
            ReactiveRedisTemplate<String, String> redisTemplate,
            @Value("${security.redis.session-prefix:auth:user:session:}") String sessionPrefix
    ) {
        this.redisTemplate = redisTemplate;
        this.sessionPrefix = sessionPrefix;
    }

    @PostConstruct
    public void init() {
        SecretKey key = Keys.hmacShaKeyFor(secretKey.getBytes(StandardCharsets.UTF_8));
        this.jwtParser = Jwts.parser()
                .verifyWith(key)
                .build();
    }

    public Mono<TokenValidationResult> validateToken(String token) {
        if (token == null || token.isEmpty()) {
            return Mono.just(TokenValidationResult.rejected(RejectionReason.MISSING_TOKEN));
        }

        Claims claims;
        try {
            claims = jwtParser.parseSignedClaims(token).getPayload();
        } catch (io.jsonwebtoken.ExpiredJwtException e) {
            return Mono.just(TokenValidationResult.rejected(RejectionReason.EXPIRED));
        } catch (Exception e) {
            log.debug("JWT could not be parsed or verified: {}", e.toString());
            return Mono.just(TokenValidationResult.rejected(RejectionReason.INVALID_TOKEN));
        }

        String subjectStr = claims.getSubject();
        Long parsedUserId = null;
        if (subjectStr != null && !subjectStr.isEmpty()) {
            try {
                parsedUserId = Long.parseLong(subjectStr);
            } catch (NumberFormatException e) {

                parsedUserId = claims.get("userId", Long.class);
            }
        }
        final Long userId = parsedUserId;

        final String language = claims.get("lang", String.class);
        final String email = claims.get("email", String.class);
        final String jti = claims.get("jti", String.class);
        @SuppressWarnings("unchecked") final List<String> roles = claims.get("roles", List.class);

        if (userId != null && jti != null) {
            return validateSession(userId, jti, email, roles, language);
        }

        return Mono.just(TokenValidationResult.authenticated(email, userId, roles, jti, language));
    }

    private Mono<TokenValidationResult> validateSession(Long userId, String jti, String email, List<String> roles, String language) {
        String mobileSessionKey = sessionPrefix + userId + ":mobile";
        String webSessionKey = sessionPrefix + userId + ":web";
        String legacySessionKey = sessionPrefix + userId;
        long now = Instant.now().getEpochSecond();
        TokenValidationResult ok = TokenValidationResult.authenticated(email, userId, roles, jti, language);
        TokenValidationResult missing = TokenValidationResult.rejected(RejectionReason.SESSION_NOT_FOUND);

        // Reactive ZSET score() is Mono.empty() when the member is absent — NOT Mono.just(null).
        // Nested flatMap without switchIfEmpty therefore dropped the whole auth filter Mono,
        // which WebFlux completes as HTTP 200 with an empty body. Web logins store JTIs under
        // :web, so every authenticated admin/browser call hit that path.
        return scoreIfActive(mobileSessionKey, jti, now)
                .switchIfEmpty(scoreIfActive(webSessionKey, jti, now))
                .switchIfEmpty(scoreIfActive(legacySessionKey, jti, now))
                .map(ignored -> ok)
                .defaultIfEmpty(missing);
    }

    private Mono<Double> scoreIfActive(String key, String jti, long nowEpochSeconds) {
        return redisTemplate.opsForZSet().score(key, jti)
                .filter(score -> score != null && score > nowEpochSeconds);
    }

    /**
     * Why a token was rejected. Exposed so the gateway can log (and unit test) the exact cause
     * instead of collapsing every failure into "unauthorized".
     */
    public enum RejectionReason {
        MISSING_TOKEN,
        INVALID_TOKEN,
        EXPIRED,
        SESSION_NOT_FOUND
    }

    public static class TokenValidationResult {
        public final boolean valid;
        public final String email;
        public final Long userId;
        public final List<String> roles;
        public final String jti;
        public final String language;
        public final RejectionReason rejectionReason;

        public TokenValidationResult(boolean valid, String email, Long userId, List<String> roles, String jti, String language) {
            this(valid, email, userId, roles, jti, language,
                    valid ? null : RejectionReason.INVALID_TOKEN);
        }

        public TokenValidationResult(boolean valid, String email, Long userId, List<String> roles, String jti, String language,
                                     RejectionReason rejectionReason) {
            this.valid = valid;
            this.email = email;
            this.userId = userId;
            this.roles = roles;
            this.jti = jti;
            this.language = language;
            this.rejectionReason = rejectionReason;
        }

        public static TokenValidationResult authenticated(String email, Long userId, List<String> roles, String jti, String language) {
            return new TokenValidationResult(true, email, userId, roles, jti, language, null);
        }

        public static TokenValidationResult rejected(RejectionReason reason) {
            return new TokenValidationResult(false, null, null, null, null, null, reason);
        }
    }
}
