package com.ercopac.ercopac_tracker.security;

import com.ercopac.ercopac_tracker.auth.AccountCredentialService.UserSessionsRevokedEvent;
import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.ticketing.service.TicketService;
import com.ercopac.ercopac_tracker.ticketing.websocket.TicketWebSocketHandler;
import com.ercopac.ercopac_tracker.ticketing.websocket.TicketWebSocketHandshakeInterceptor;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import com.ercopac.ercopac_tracker.user.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Real signed JWTs against the account state: the auth_version check of the filter and the ticket WebSocket. */
@ExtendWith(MockitoExtension.class)
class AuthVersionRevocationTest {

    private static final String SECRET = "unit-test-jwt-secret-at-least-32-bytes!!";

    @Mock UserRepository userRepository;
    @Mock FilterChain chain;
    @Mock TicketService ticketService;

    private final JwtService jwtService = new JwtService(SECRET);
    private AppUser sara;
    private AppUser other;
    private Organisation organisation;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        organisation = new Organisation();
        organisation.setId(10L);
        organisation.setName("Tenant");
        sara = user(7L, "sara@example.com");
        other = user(8L, "other@example.com");
        lenient().when(userRepository.findByEmail1("sara@example.com")).thenReturn(Optional.of(sara));
        lenient().when(userRepository.findByEmail1("other@example.com")).thenReturn(Optional.of(other));
        lenient().when(userRepository.findWithOrganisationById(7L)).thenReturn(Optional.of(sara));
        lenient().when(userRepository.findWithOrganisationById(8L)).thenReturn(Optional.of(other));
    }

    @Test
    void tokenOfTheCurrentGenerationAuthenticates() throws Exception {
        assertThat(filter(token(sara, 0L), true)).isEqualTo(200);
    }

    @Test
    void tokensOfAnEarlierGenerationAreRefusedAndOtherUsersAreUnaffected() throws Exception {
        String first = token(sara, 0L);
        String second = token(sara, 0L);
        String others = token(other, 0L);

        revoke(sara);

        assertThat(filter(first, true)).isEqualTo(401);
        assertThat(filter(second, true)).isEqualTo(401);
        assertThat(filter(others, true)).isEqualTo(200);
        assertThat(filter(token(sara, 1L), true)).isEqualTo(200);
    }

    @Test
    void aTokenFromAFutureOrForgedGenerationIsRefused() throws Exception {
        assertThat(filter(token(sara, 5L), true)).isEqualTo(401);
    }

    @Test
    void legacyTokensWorkOnlyUntilTheFirstRevocationAndOnlyWhileAllowed() throws Exception {
        String legacy = legacyToken(sara);
        assertThat(jwtService.extractAuthVersion(legacy)).isNull();

        assertThat(filter(legacy, true)).isEqualTo(200);
        assertThat(filter(legacy, false)).isEqualTo(401);

        revoke(sara);
        assertThat(filter(legacy, true)).isEqualTo(401);
    }

    @Test
    void authVersionRule() {
        assertThat(JwtService.authVersionMatches(3L, 3L, false)).isTrue();
        assertThat(JwtService.authVersionMatches(2L, 3L, true)).isFalse();
        assertThat(JwtService.authVersionMatches(null, 0L, true)).isTrue();
        assertThat(JwtService.authVersionMatches(null, 0L, false)).isFalse();
        assertThat(JwtService.authVersionMatches(null, 1L, true)).isFalse();
    }

    @Test
    void webSocketHandshakeRefusesARevokedToken() {
        TicketWebSocketHandshakeInterceptor interceptor = new TicketWebSocketHandshakeInterceptor(jwtService, userRepository, true);
        String jwt = token(sara, 0L);

        Map<String, Object> attributes = new HashMap<>();
        assertThat(handshake(interceptor, jwt, attributes)).isTrue();
        assertThat(attributes).containsEntry("userId", 7L);

        revoke(sara);
        MockHttpServletResponse refused = new MockHttpServletResponse();
        assertThat(interceptor.beforeHandshake(request(jwt), new ServletServerHttpResponse(refused), null, new HashMap<>())).isFalse();
        assertThat(refused.getStatus()).isEqualTo(401);
    }

    @Test
    void openWebSocketCannotActAfterRevocationAndIsClosedByTheEvent() throws Exception {
        TicketWebSocketHandshakeInterceptor interceptor = new TicketWebSocketHandshakeInterceptor(jwtService, userRepository, true);
        TicketWebSocketHandler handler = new TicketWebSocketHandler(ticketService, new ObjectMapper(), interceptor);
        Map<String, Object> attributes = new HashMap<>();
        assertThat(handshake(interceptor, token(sara, 0L), attributes)).isTrue();
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getAttributes()).thenReturn(attributes);
        when(session.isOpen()).thenReturn(true);
        handler.afterConnectionEstablished(session);

        revoke(sara);
        handler.handleMessage(session, new TextMessage("{\"action\":\"message\",\"ticketId\":3,\"message\":\"hi\"}"));

        verify(session).close(org.mockito.ArgumentMatchers.argThat((CloseStatus status) -> status.getCode() == 4401));
        verify(ticketService, never()).addMessageForUser(anyLong(), anyLong(), any());

        WebSocketSession otherSession = mock(WebSocketSession.class);
        Map<String, Object> otherAttributes = new HashMap<>();
        assertThat(handshake(interceptor, token(sara, 1L), otherAttributes)).isTrue();
        when(otherSession.getAttributes()).thenReturn(otherAttributes);
        when(otherSession.isOpen()).thenReturn(true);
        handler.afterConnectionEstablished(otherSession);
        handler.onSessionsRevoked(new UserSessionsRevokedEvent(7L));
        verify(otherSession).close(org.mockito.ArgumentMatchers.argThat((CloseStatus status) -> status.getCode() == 4401));
    }

    // ---------- helpers ----------

    private AppUser user(Long id, String email) {
        AppUser user = new AppUser("User " + id, email, "hash", Role.H24_LEAD);
        ReflectionTestUtils.setField(user, "id", id);
        user.setOrganisation(organisation);
        user.setActive(true);
        return user;
    }

    private void revoke(AppUser user) {
        // What UserRepository.incrementAuthVersion does in the database
        ReflectionTestUtils.setField(user, "authVersion", user.getAuthVersion() + 1);
    }

    private String token(AppUser user, Long authVersion) {
        return jwtService.generateToken(user.getId(), user.getEmail(), user.getFullName(), List.of("H24_LEAD"),
                10L, "Tenant", "INTERNAL", authVersion, 3_600_000L);
    }

    private String legacyToken(AppUser user) {
        return jwtService.generateToken(user.getId(), user.getEmail(), user.getFullName(), List.of("H24_LEAD"),
                10L, "Tenant", "INTERNAL", 3_600_000L);
    }

    private int filter(String jwt, boolean acceptLegacyTokens) throws Exception {
        SecurityContextHolder.clearContext();
        JwtAuthFilter filter = new JwtAuthFilter(jwtService, userRepository, acceptLegacyTokens);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users/me/preferences");
        request.setServletPath("/api/users/me/preferences");
        request.addHeader("Authorization", "Bearer " + jwt);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        SecurityContextHolder.clearContext();
        return response.getStatus();
    }

    private static boolean handshake(TicketWebSocketHandshakeInterceptor interceptor, String jwt, Map<String, Object> attributes) {
        return interceptor.beforeHandshake(request(jwt), new ServletServerHttpResponse(new MockHttpServletResponse()), null, attributes);
    }

    private static ServletServerHttpRequest request(String jwt) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ws/tickets");
        request.setQueryString("token=" + jwt);
        return new ServletServerHttpRequest(request);
    }
}
