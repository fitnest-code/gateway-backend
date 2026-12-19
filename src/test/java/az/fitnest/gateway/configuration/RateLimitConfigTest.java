package az.fitnest.gateway.configuration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Auth rate-limit keys must name the real identity-backend endpoints. */
class RateLimitConfigTest {

    private final RateLimitConfig config = new RateLimitConfig();

    @Test
    void everyLoginVersionGetsTheStrictLoginLimit() {
        for (String path : new String[]{"/api/v1/auth/login", "/api/v2/auth/login", "/api/v3/auth/login",
                "/api/v3/auth/login/verify"}) {
            assertThat(config.getRateLimitKey(path, "POST")).as(path).isEqualTo("auth.login.post");
        }
        assertThat(config.getLimit("auth.login.post")).isEqualTo(20);
    }

    @Test
    void otpVerifyResendAndPasswordRecoveryUseTheirOwnLimits() {
        assertThat(config.getRateLimitKey("/api/v1/auth/otp/verify", "POST")).isEqualTo("auth.verify-otp.post");
        assertThat(config.getRateLimitKey("/api/v1/auth/otp/registration/register/resend", "POST"))
                .isEqualTo("auth.resend-otp.post");
        assertThat(config.getRateLimitKey("/api/v1/auth/password-recovery/forgot-password", "POST"))
                .isEqualTo("auth.send-reset-password-link.post");
        assertThat(config.getRateLimitKey("/api/v1/auth/password-recovery/admin/forgot-password", "POST"))
                .isEqualTo("auth.send-reset-password-link.post");
        assertThat(config.getRateLimitKey("/api/v1/auth/password-recovery/reset-password", "POST"))
                .isEqualTo("auth.reset-password.post");
        assertThat(config.getRateLimitKey("/api/v2/auth/social/google/login/add-number/otp/request", "POST"))
                .isEqualTo("auth.request-otp.post");
    }

    @Test
    void pathVariantsCannotEscapeTheLoginBucket() {
        for (String path : new String[]{"/api/v1/auth/login/", "/api/v1/auth/login;x=1", "/api/v1/auth/%6Cogin",
                "/api//v1/auth/login", "/api/v3/auth/login;jsessionid=a/verify"}) {
            assertThat(config.getRateLimitKey(path, "POST")).as(path).isEqualTo("auth.login.post");
        }
        assertThat(RateLimitConfig.canonicalPath("/api/v1/auth/%6Cogin/")).isEqualTo("/api/v1/auth/login");
        assertThat(config.getRateLimitKey("/api/v1/auth/otp/verify/", "POST")).isEqualTo("auth.verify-otp.post");
    }
}
