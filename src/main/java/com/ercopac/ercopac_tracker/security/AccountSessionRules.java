package com.ercopac.ercopac_tracker.security;

import com.ercopac.ercopac_tracker.organisation.domain.OrganisationStatus;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;

import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Whether a signed JWT still describes the account as it is now. Shared by the HTTP filter and the
 * ticket WebSocket, so a token refused by one is refused by the other.
 */
public final class AccountSessionRules {

    /** Property that keeps accepting JWTs issued before the authVersion claim existed. */
    public static final String ACCEPT_LEGACY_TOKENS_PROPERTY = "${auth.jwt.accept-legacy-tokens:true}";

    private AccountSessionRules() {
    }

    /**
     * The account must be active, belong to an active organisation (except the platform owner) and
     * still have the user id, roles, organisation and session generation (auth_version) the token
     * was issued with.
     */
    public static boolean isCurrentAccountStateValid(JwtService jwtService, String token, AppUser user,
                                                     boolean acceptLegacyTokens) {
        if (user == null || !user.isActive() || user.getRoles().isEmpty()) {
            return false;
        }

        if (!user.hasRole(Role.PLATFORM_OWNER) && user.getOrganisation() == null) {
            return false;
        }

        if (!JwtService.authVersionMatches(jwtService.extractAuthVersion(token), user.getAuthVersion(),
                acceptLegacyTokens)) {
            return false;
        }

        Long tokenUserId = jwtService.extractUserId(token);
        Set<String> tokenRoles = jwtService.extractRoles(token).stream()
                .map(role -> role.replaceFirst("^ROLE_", ""))
                .collect(Collectors.toSet());
        Long tokenOrganisationId = jwtService.extractOrganisationId(token);
        Long currentOrganisationId = user.getOrganisation() == null
                ? null
                : user.getOrganisation().getId();
        Set<String> currentRoles = user.getRoles().stream().map(Enum::name)
                .collect(Collectors.toSet());

        if (!user.getId().equals(tokenUserId)
                || !currentRoles.equals(tokenRoles)
                || !Objects.equals(currentOrganisationId, tokenOrganisationId)) {
            return false;
        }

        return user.getOrganisation() == null
                || (user.getOrganisation().isActive()
                && user.getOrganisation().getStatus() != OrganisationStatus.SUSPENDED);
    }
}
