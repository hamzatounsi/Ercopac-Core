package com.ercopac.ercopac_tracker.auth.twofactor;

import com.ercopac.ercopac_tracker.auth.twofactor.TrustedDeviceService.IssuedDevice;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * The projectum_device cookie. HttpOnly so page scripts can never read it, and scoped to /api/auth
 * so it is only sent to the sign-in endpoints.
 */
@Component
public class TrustedDeviceCookie {

    public static final String NAME = "projectum_device";
    static final String PATH = "/api/auth";

    private final boolean secure;

    public TrustedDeviceCookie(@Value("${auth.two-factor.cookie-secure:true}") boolean secure) {
        this.secure = secure;
    }

    public String read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (NAME.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    public void write(HttpServletResponse response, IssuedDevice device) {
        ResponseCookie cookie = ResponseCookie.from(NAME, device.token())
                .httpOnly(true)
                .secure(secure)
                .sameSite("Strict")
                .path(PATH)
                .maxAge(device.maxAge())
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
