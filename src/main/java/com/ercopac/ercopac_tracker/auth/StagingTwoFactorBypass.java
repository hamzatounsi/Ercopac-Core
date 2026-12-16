package com.ercopac.ercopac_tracker.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Staging-only switch that skips the e-mail sign-in code, so testers can sign in without a mailbox.
 *
 * Off unless PROJECTUM_SKIP_EMAIL_2FA=true. When requested, it is honoured only if
 * PROJECTUM_DEPLOYMENT_ENV=staging AND the Spring "staging" profile is active AND no "prod" or
 * "production" profile is active. Any other combination stops the application at startup (fail closed):
 * a copied staging setting can never quietly disable 2FA in production.
 *
 * The password check, account locking, account and organisation state, RBAC and tenancy are unchanged;
 * only the code step is skipped, and the JWT goes through the normal authVersion-aware issuance, so a
 * password reset revokes it like any other session.
 */
@Component
public class StagingTwoFactorBypass {

    private static final Logger log = LoggerFactory.getLogger(StagingTwoFactorBypass.class);
    static final String STAGING = "staging";

    private final boolean active;

    public StagingTwoFactorBypass(
            Environment environment,
            @Value("${PROJECTUM_SKIP_EMAIL_2FA:false}") boolean requested,
            @Value("${PROJECTUM_DEPLOYMENT_ENV:}") String deploymentEnvironment
    ) {
        this.active = resolve(requested, deploymentEnvironment,
                environment.acceptsProfiles(Profiles.of(STAGING)),
                environment.acceptsProfiles(Profiles.of("prod | production")));
        if (active) {
            log.warn("E-mail sign-in codes are SKIPPED: staging-only bypass is active "
                    + "(PROJECTUM_DEPLOYMENT_ENV=staging, PROJECTUM_SKIP_EMAIL_2FA=true)");
        }
    }

    static boolean resolve(boolean requested, String deploymentEnvironment,
                           boolean stagingProfile, boolean productionProfile) {
        if (!requested) {
            return false;
        }
        boolean stagingDeployment = deploymentEnvironment != null
                && STAGING.equalsIgnoreCase(deploymentEnvironment.trim());
        if (!stagingDeployment || !stagingProfile || productionProfile) {
            throw new IllegalStateException("PROJECTUM_SKIP_EMAIL_2FA=true is only allowed on staging "
                    + "(PROJECTUM_DEPLOYMENT_ENV=staging with the Spring 'staging' profile and no production "
                    + "profile). Remove it from this environment.");
        }
        return true;
    }

    public boolean isActive() {
        return active;
    }
}
