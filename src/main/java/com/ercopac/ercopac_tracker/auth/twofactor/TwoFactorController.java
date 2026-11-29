package com.ercopac.ercopac_tracker.auth.twofactor;

import com.ercopac.ercopac_tracker.auth.AuthDtos.LoginResponse;
import com.ercopac.ercopac_tracker.auth.AuthDtos.TwoFactorChallengeResponse;
import com.ercopac.ercopac_tracker.auth.AuthDtos.TwoFactorResendRequest;
import com.ercopac.ercopac_tracker.auth.AuthDtos.TwoFactorVerifyRequest;
import com.ercopac.ercopac_tracker.auth.AuthService;
import com.ercopac.ercopac_tracker.auth.AuthService.LoginResult;
import com.ercopac.ercopac_tracker.auth.LoginClient;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

/** Public like /api/auth/login: the caller proves itself with the challengeId from the login response. */
@RestController
@RequestMapping("/api/auth/2fa")
public class TwoFactorController {

    private final AuthService authService;
    private final TrustedDeviceCookie trustedDeviceCookie;

    public TwoFactorController(AuthService authService, TrustedDeviceCookie trustedDeviceCookie) {
        this.authService = authService;
        this.trustedDeviceCookie = trustedDeviceCookie;
    }

    @PostMapping("/verify")
    public LoginResponse verify(
            @RequestBody(required = false) TwoFactorVerifyRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        LoginResult result = authService.verifyTwoFactor(request, LoginClient.from(httpRequest));
        if (result.trustedDevice() != null) {
            trustedDeviceCookie.write(httpResponse, result.trustedDevice());
        }
        return result.response();
    }

    @PostMapping("/resend")
    public TwoFactorChallengeResponse resend(
            @RequestBody(required = false) TwoFactorResendRequest request,
            HttpServletRequest httpRequest
    ) {
        return authService.resendTwoFactorCode(request, LoginClient.from(httpRequest));
    }
}
