package com.ercopac.ercopac_tracker.auth.twofactor;

import com.ercopac.ercopac_tracker.user.AppUser;

import java.time.Duration;

/** Delivers a sign-in code to the user. Throws if the code could not be sent. */
public interface TwoFactorCodeSender {

    void sendCode(AppUser user, String code, Duration validity, String ipAddress, String userAgent);
}
