package az.fitnest.gateway.configuration;

import az.fitnest.gateway.security.LandingPath;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

@Component
@ConfigurationProperties(prefix = "fitnest.rate-limit")
public class RateLimitConfig {

    // Real identity login endpoints: /api/v1|v2|v3/auth/login and v3 /login/verify.
    private static final java.util.regex.Pattern AUTH_LOGIN =
            java.util.regex.Pattern.compile("/api/v\\d+/auth/login(/verify)?");

    private Map<String, Integer> limits = new HashMap<>();

    public RateLimitConfig() {
        limits.put("auth.login.post", 20); // per IP: shared carrier NAT / Wi-Fi must not lock out real users
        limits.put("auth.verify-otp.post", 5);
        limits.put("auth.request-otp.post", 3);
        limits.put("auth.resend-otp.post", 3);
        limits.put("auth.daily-otp.post", 10);
        limits.put("auth.send-reset-password-link.post", 2);
        limits.put("auth.reset-password.post", 5);

        limits.put("general.write", 60);
        limits.put("general.read", 300);
        limits.put("landing.read", 120);
        limits.put("landing.media.get", 90);
        limits.put("landing.write", 20);
        limits.put("landing.contact-messages.post", 8);
        limits.put("landing.contact-messages.daily", 40);
        limits.put("landing.bmi-requests.post", 5);
        limits.put("landing.bmi-requests.daily", 15);
        limits.put("landing.partner-applications.post", 5);
        limits.put("landing.partner-applications.daily", 15);
        limits.put("bmi.calculate.post", 20);
    }

    public int getDailyLimit(String rateLimitKey) {
        if ("landing.contact-messages.post".equals(rateLimitKey)) {
            return limits.getOrDefault("landing.contact-messages.daily", 40);
        }
        if ("landing.bmi-requests.post".equals(rateLimitKey)) {
            return limits.getOrDefault("landing.bmi-requests.daily", 15);
        }
        if ("landing.partner-applications.post".equals(rateLimitKey)) {
            return limits.getOrDefault("landing.partner-applications.daily", 15);
        }
        return 0;
    }

    /**
     * Same view of the path the router uses: percent-decoded segments, matrix params (";x=1"),
     * empty segments and the trailing slash dropped. Keeps "/auth/login/", "/auth/login;x=1" and
     * "/auth/%6Cogin" from escaping the strict auth buckets.
     */
    public static String canonicalPath(String path) {
        StringBuilder sb = new StringBuilder();
        for (var element : org.springframework.http.server.PathContainer.parsePath(path).elements()) {
            if (element instanceof org.springframework.http.server.PathContainer.PathSegment segment
                    && !segment.valueToMatch().isEmpty()) {
                sb.append('/').append(segment.valueToMatch());
            }
        }
        return sb.length() == 0 ? "/" : sb.toString();
    }

    public int getLimit(String key) {
        return limits.getOrDefault(key, 300);
    }

    public String getReadCategory(String path) {
        if (path.startsWith("/api/v1/auth/")) {
            return "AUTH_GET";
        } else if (path.startsWith("/api/v1/me/") || path.startsWith("/api/v2/me")) {
            return "ME_GET";
        } else if (LandingPath.isMedia(path) || path.startsWith("/api/v1/public/landing/goals/images/")
                || path.startsWith("/api/v1/public/landing/media/")) {
            return "LANDING_MEDIA_GET";
        } else if (path.startsWith("/api/v1/public/landing/") || path.startsWith("/api/v2/public/landing/")
                || path.equals("/api/v1/goals")
                || path.startsWith("/api/v1/goals/")) {
            return "LANDING_GET";
        } else if (path.startsWith("/api/v1/media/")) {
            return "MEDIA_GET";
        } else {
            return "GENERAL_GET";
        }
    }

    public String getRateLimitKey(String rawPath, String method) {
        String path = canonicalPath(rawPath);
        boolean isRead = "GET".equals(method);
        boolean isWrite = Arrays.asList("POST", "PUT", "DELETE", "PATCH").contains(method);

        if (isWrite && AUTH_LOGIN.matcher(path).matches()) {
            return "auth.login.post";
        } else if (isWrite && path.endsWith("/resend")) {
            return "auth.resend-otp.post";
        } else if (isWrite && path.endsWith("/otp/verify")) {
            return "auth.verify-otp.post";
        } else if (isWrite && path.startsWith("/api/v1/auth/password-recovery/")) {
            if (path.endsWith("/forgot-password")) {
                return "auth.send-reset-password-link.post";
            }
            if (path.endsWith("/reset-password")) {
                return "auth.reset-password.post";
            }
        }

        if (path.contains("/otp/") && isWrite) {
             return "auth.request-otp.post";
        }

        if (LandingPath.isMedia(path) && isRead) {
            return "landing.media.get";
        }
        if (LandingPath.matches(path)) {
            String form = "landing." + LandingPath.formName(path) + ".post";
            return limits.containsKey(form) ? form : "landing.write";
        }
        if (path.startsWith("/api/v1/public/landing/contact-messages") && isWrite) {
            return "landing.contact-messages.post";
        }
        if (path.startsWith("/api/v1/public/landing/bmi-requests") && isWrite) {
            return "landing.bmi-requests.post";
        }
        if (path.startsWith("/api/v1/public/landing/partner-applications") && isWrite) {
            return "landing.partner-applications.post";
        }
        if (path.startsWith("/api/v1/public/landing/") && isWrite) {
            return "landing.write";
        }
        if (path.startsWith("/api/v1/bmi/") && isWrite) {
            return "bmi.calculate.post";
        }

        if (isWrite) {
            return "general.write";
        }
        if (path.startsWith("/api/v1/public/landing/goals/images/") || path.startsWith("/api/v1/public/landing/media/")) {
            return "landing.media.get";
        }
        if (path.startsWith("/api/v1/public/landing/") || path.startsWith("/api/v2/public/landing/")
                || path.equals("/api/v1/goals")
                || path.startsWith("/api/v1/goals/")) {
            return "landing.read";
        }
        if (isRead) {
            return "general.read";
        }

        return "general.read";
    }

    public Map<String, Integer> getLimits() {
        return limits;
    }

    public void setLimits(Map<String, Integer> limits) {
        this.limits = limits;
    }
}
