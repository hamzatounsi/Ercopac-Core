package com.ercopac.ercopac_tracker.ticketing.websocket;

import com.ercopac.ercopac_tracker.security.AccountSessionRules;
import com.ercopac.ercopac_tracker.security.JwtService;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

@Component
public class TicketWebSocketHandshakeInterceptor implements HandshakeInterceptor {

    /** Session attribute: the JWT the connection was opened with, re-checked for every message. */
    static final String TOKEN_ATTRIBUTE = "token";

    private final JwtService jwtService;
    private final UserRepository userRepository;
    private final boolean acceptLegacyTokens;

    @Autowired
    public TicketWebSocketHandshakeInterceptor(JwtService jwtService, UserRepository userRepository,
                                               @Value(AccountSessionRules.ACCEPT_LEGACY_TOKENS_PROPERTY) boolean acceptLegacyTokens) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
        this.acceptLegacyTokens = acceptLegacyTokens;
    }

    @Override
    public boolean beforeHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Map<String, Object> attributes
    ) {
        try {
            String token = queryParameter(request.getURI().getRawQuery(), "token");
            // Same rules as the HTTP filter: signature, expiry, active account and organisation,
            // unchanged roles, and a session generation not revoked by a password change
            AppUser user = currentUser(token);
            if (user == null) {
                response.setStatusCode(HttpStatus.UNAUTHORIZED);
                return false;
            }

            attributes.put("userId", user.getId());
            attributes.put("roles", user.getRoles().stream().map(Enum::name).toList());
            attributes.put(TOKEN_ATTRIBUTE, token);
            return true;
        } catch (Exception ex) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
    }

    @Override
    public void afterHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Exception exception
    ) {
        // Authentication is completed before the WebSocket session is created.
    }

    /** The account the token still authenticates, or null when it no longer does. */
    AppUser currentUser(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            Long userId = jwtService.extractUserId(token);
            AppUser user = userId == null ? null : userRepository.findWithOrganisationById(userId).orElse(null);
            return AccountSessionRules.isCurrentAccountStateValid(jwtService, token, user, acceptLegacyTokens)
                    ? user
                    : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private String queryParameter(String query, String name) {
        if (query == null || query.isBlank()) {
            return "";
        }

        return Arrays.stream(query.split("&"))
                .map(pair -> pair.split("=", 2))
                .filter(pair -> pair.length == 2 && name.equals(pair[0]))
                .map(pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8))
                .findFirst()
                .orElse("");
    }
}
