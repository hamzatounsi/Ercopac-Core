package com.ercopac.ercopac_tracker.ticketing.websocket;

import com.ercopac.ercopac_tracker.config.CorsConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Configuration(proxyBeanMethods = false)
@EnableWebSocket
public class TicketWebSocketConfig implements WebSocketConfigurer {

    private final TicketWebSocketHandler ticketWebSocketHandler;
    private final TicketWebSocketHandshakeInterceptor handshakeInterceptor;
    private final String[] allowedOrigins;

    public TicketWebSocketConfig(
            TicketWebSocketHandler ticketWebSocketHandler,
            TicketWebSocketHandshakeInterceptor handshakeInterceptor,
            @Value("${app.frontend-base-url:http://localhost:4200}") String frontendBaseUrl,
            @Value(CorsConfig.ALLOWED_ORIGINS_PROPERTY) List<String> corsAllowedOrigins
    ) {
        this.ticketWebSocketHandler = ticketWebSocketHandler;
        this.handshakeInterceptor = handshakeInterceptor;
        this.allowedOrigins = allowedOrigins(frontendBaseUrl, corsAllowedOrigins);
    }

    /**
     * The configured public URL plus the origins CORS already trusts: while both
     * https://projectumall.com and https://www.projectumall.com serve the app, live ticket
     * updates must work on either (previously only FRONTEND_BASE_URL was accepted).
     */
    static String[] allowedOrigins(String frontendBaseUrl, List<String> corsAllowedOrigins) {
        Set<String> origins = new LinkedHashSet<>();
        origins.add(frontendBaseUrl.trim().replaceAll("/+$", ""));
        corsAllowedOrigins.stream().map(String::trim).filter(origin -> !origin.isEmpty()).forEach(origins::add);
        origins.add("http://127.0.0.1:4200");
        return origins.toArray(String[]::new);
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(ticketWebSocketHandler, "/ws/tickets")
                .addInterceptors(handshakeInterceptor)
                .setAllowedOrigins(allowedOrigins);
    }
}
