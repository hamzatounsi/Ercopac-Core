package com.ercopac.ercopac_tracker.auth;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The staging e-mail code bypass can never be switched on outside staging. */
class StagingTwoFactorBypassTest {

    @Test
    void offByDefaultEverywhere() {
        assertThat(StagingTwoFactorBypass.resolve(false, null, false, false)).isFalse();
        assertThat(StagingTwoFactorBypass.resolve(false, "staging", true, false)).isFalse();
        assertThat(StagingTwoFactorBypass.resolve(false, "production", false, true)).isFalse();
    }

    @Test
    void activeOnlyForTheStagingDeploymentWithTheStagingProfile() {
        assertThat(StagingTwoFactorBypass.resolve(true, "staging", true, false)).isTrue();
        assertThat(StagingTwoFactorBypass.resolve(true, " STAGING ", true, false)).isTrue();
    }

    @Test
    void requestingItAnywhereElseRefusesToStart() {
        for (Object[] c : new Object[][]{
                {"production", false, false},   // production deployment, default profile
                {"production", true, false},    // production deployment with a copied staging profile
                {"staging", false, false},      // staging variable but production (default) profile
                {"staging", true, true},        // staging + prod profile together
                {"", true, false},              // deployment environment not set
                {null, true, false},
                {"stage", true, false}}) {
            assertThatThrownBy(() -> StagingTwoFactorBypass.resolve(true, (String) c[0], (Boolean) c[1], (Boolean) c[2]))
                    .as("env=%s stagingProfile=%s prodProfile=%s", c)
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    // Spring wiring: the real environment variables and profiles

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(StagingTwoFactorBypass.class);

    @Test
    void productionContextWithTheStagingVariablesFailsToStart() {
        runner.withPropertyValues("PROJECTUM_SKIP_EMAIL_2FA=true", "PROJECTUM_DEPLOYMENT_ENV=production")
                .run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("PROJECTUM_SKIP_EMAIL_2FA=true", "PROJECTUM_DEPLOYMENT_ENV=staging")
                .run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("PROJECTUM_SKIP_EMAIL_2FA=true", "PROJECTUM_DEPLOYMENT_ENV=staging")
                .withInitializer(context -> context.getEnvironment().setActiveProfiles("staging", "prod"))
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void productionContextWithoutTheVariableKeepsTwoFactor() {
        runner.run(context -> assertThat(context.getBean(StagingTwoFactorBypass.class).isActive()).isFalse());
        runner.withPropertyValues("PROJECTUM_DEPLOYMENT_ENV=production")
                .run(context -> assertThat(context.getBean(StagingTwoFactorBypass.class).isActive()).isFalse());
    }

    @Test
    void stagingContextWithBothVariablesSkipsTheCode() {
        runner.withPropertyValues("PROJECTUM_SKIP_EMAIL_2FA=true", "PROJECTUM_DEPLOYMENT_ENV=staging")
                .withInitializer(context -> context.getEnvironment().setActiveProfiles("staging"))
                .run(context -> assertThat(context.getBean(StagingTwoFactorBypass.class).isActive()).isTrue());
    }
}
