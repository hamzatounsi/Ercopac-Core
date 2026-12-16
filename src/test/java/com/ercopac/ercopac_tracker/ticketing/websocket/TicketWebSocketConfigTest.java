package com.ercopac.ercopac_tracker.ticketing.websocket;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TicketWebSocketConfigTest {

    @Test
    void acceptsTheConfiguredPublicUrlAndTheOriginsCorsTrusts() {
        String[] origins = TicketWebSocketConfig.allowedOrigins("https://projectumall.com/",
                List.of("https://projectumall.com", " https://www.projectumall.com", ""));

        assertThat(origins).containsExactly("https://projectumall.com", "https://www.projectumall.com",
                "http://127.0.0.1:4200");
    }

    @Test
    void stagingStaysOnItsOwnOrigin() {
        String[] origins = TicketWebSocketConfig.allowedOrigins("https://staging.projectumall.com",
                List.of("https://staging.projectumall.com"));

        assertThat(origins).containsExactly("https://staging.projectumall.com", "http://127.0.0.1:4200");
    }
}
