package com.ercopac.ercopac_tracker.auth;

import jakarta.servlet.http.HttpServletRequest;

/** Where a sign-in comes from, for the audit log, the code e-mail and the trusted-device label. */
public record LoginClient(String ipAddress, String userAgent) {

    public static LoginClient from(HttpServletRequest request) {
        String forwardedFor = request.getHeader("X-Forwarded-For");
        String ipAddress = forwardedFor != null && !forwardedFor.isBlank()
                ? forwardedFor.split(",")[0].trim()
                : request.getRemoteAddr();
        return new LoginClient(ipAddress, request.getHeader("User-Agent"));
    }
}
