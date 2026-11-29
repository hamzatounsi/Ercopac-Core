package com.ercopac.ercopac_tracker.auth.twofactor;

/** Short "Browser · OS" description of a User-Agent header, for the sign-in code e-mail. */
final class DeviceLabels {

    private DeviceLabels() {}

    static String describe(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return "?";
        }
        String browser = browser(userAgent);
        String os = os(userAgent);
        return os == null ? browser : browser + " · " + os;
    }

    // Order matters: Edge and Opera also say "Chrome", Chrome also says "Safari"
    private static String browser(String ua) {
        if (ua.contains("Edg/")) return "Edge";
        if (ua.contains("OPR/") || ua.contains("Opera")) return "Opera";
        if (ua.contains("Firefox/")) return "Firefox";
        if (ua.contains("Chrome/") || ua.contains("CriOS/")) return "Chrome";
        if (ua.contains("Safari/")) return "Safari";
        return "Browser";
    }

    // Android user agents also say "Linux"; iOS ones also say "Mac OS X"
    private static String os(String ua) {
        if (ua.contains("Windows")) return "Windows";
        if (ua.contains("Android")) return "Android";
        if (ua.contains("iPhone") || ua.contains("iPad")) return "iOS";
        if (ua.contains("Mac OS X") || ua.contains("Macintosh")) return "macOS";
        if (ua.contains("Linux")) return "Linux";
        return null;
    }
}
