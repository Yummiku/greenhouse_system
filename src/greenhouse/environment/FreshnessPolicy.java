package greenhouse.environment;

import greenhouse.config.LocalSettings;

/** Data age policy is independent from browser refresh frequency. */
public final class FreshnessPolicy {
    private FreshnessPolicy() {}

    public static long seconds(String source) {
        boolean real = "real".equals(source);
        String property = real ? "greenhouse.environment.realStaleSeconds" : "greenhouse.environment.staleSeconds";
        String environment = real ? "GH_ENV_REAL_STALE_SECONDS" : "GH_ENV_STALE_SECONDS";
        long fallback = real ? 1200L : 10L;
        try {
            long value = Long.parseLong(LocalSettings.get(property, environment, Long.toString(fallback)));
            if (value < 1 || value > 604800) return fallback;
            return value;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
