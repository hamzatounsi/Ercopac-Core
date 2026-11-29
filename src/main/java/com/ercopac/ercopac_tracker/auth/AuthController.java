package com.ercopac.ercopac_tracker.auth;

import com.ercopac.ercopac_tracker.auth.AuthDtos.LoginRequest;
import com.ercopac.ercopac_tracker.auth.AuthDtos.LoginResponse;
import com.ercopac.ercopac_tracker.auth.twofactor.TrustedDeviceCookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final TrustedDeviceCookie trustedDeviceCookie;

    public AuthController(AuthService authService, TrustedDeviceCookie trustedDeviceCookie) {
        this.authService = authService;
        this.trustedDeviceCookie = trustedDeviceCookie;
    }

    /** Returns a JWT for a trusted browser, otherwise twoFactorRequired with a challengeId. */
    @PostMapping("/login")
    public LoginResponse login(@RequestBody LoginRequest req, HttpServletRequest httpRequest) {
        return authService.login(req, LoginClient.from(httpRequest), trustedDeviceCookie.read(httpRequest))
                .response();
    }
}
