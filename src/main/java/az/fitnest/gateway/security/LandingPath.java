package az.fitnest.gateway.security;

/** The website's own public addresses, {@code /landing/v{version}/…}: never tied to a signed-in user. */
public final class LandingPath {

    private static final String PREFIX = "/landing/v";

    private LandingPath() {
    }

    public static boolean matches(String path) {
        return path != null && path.startsWith(PREFIX);
    }

    /**
     * Public data is answered from memory, so reading it is not limited. A limit per address would also stop strangers:
     * behind the load balancer many visitors arrive from one address.
     */
    public static boolean isOpenRead(String path, String method) {
        return matches(path) && ("GET".equals(method) || "HEAD".equals(method));
    }

    /** {@code contact-messages} for {@code /landing/v1/contact-messages}. */
    public static String formName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }
}
