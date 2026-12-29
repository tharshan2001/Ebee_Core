package com.ebee.driver.websocket;

import com.ebee.common.config.AppProperties;
import com.ebee.common.port.AccessTokenPort;
import com.ebee.driver.dto.DriverLocationRequest;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.driver.service.DriverLocationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The app's live connection keeps the same rules for a position as the normal call. */
class DriverLocationWebSocketHandlerTest {

    private final DriverLocationService locations = mock(DriverLocationService.class);
    private final WebSocketSession session = mock(WebSocketSession.class);
    private final AccessTokenPort tokens = mock(AccessTokenPort.class);
    private final UUID driverId = UUID.randomUUID();
    private final UUID signedIn = UUID.randomUUID();
    private DriverLocationWebSocketHandler handler;

    @BeforeEach
    void setUp() {
        handler = new DriverLocationWebSocketHandler(null, tokens, null, mock(DriverRepository.class), locations,
                new ObjectMapper(), mock(AppProperties.class), Validation.buildDefaultValidatorFactory().getValidator());
        when(session.getId()).thenReturn("s1");
        when(tokens.isSignedIn(signedIn)).thenReturn(true);
        ReflectionTestUtils.setField(handler, "sessions", new ConcurrentHashMap<>(
                Map.of("s1", new DriverLocationWebSocketHandler.SessionInfo("Ravi", driverId, signedIn))));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"latitude\":200,\"longitude\":999}",
            "{\"latitude\":9.6}",
            "{\"latitude\":9.6,\"longitude\":80.0,\"accuracy\":-4}",
            "{\"latitude\":\"NaN\",\"longitude\":80.0}",
            "null"})
    void anImpossiblePositionIsRefused(String message) throws Exception {
        handler.handleTextMessage(session, new TextMessage(message));

        verifyNoInteractions(locations);
        verify(session).sendMessage(new TextMessage("ERROR:Invalid location JSON"));
    }

    @Test
    void aRealPositionIsKept() {
        handler.handleTextMessage(session, new TextMessage("{\"latitude\":9.66,\"longitude\":80.02}"));

        verify(locations).updateLocation(eq(driverId), eq("Ravi"), any(DriverLocationRequest.class));
    }

    @Test
    void signingOutEndsTheOpenConnection() throws Exception {
        when(tokens.isSignedIn(signedIn)).thenReturn(false);

        handler.handleTextMessage(session, new TextMessage("{\"latitude\":9.66,\"longitude\":80.02}"));

        verifyNoInteractions(locations);
        verify(session).close(CloseStatus.POLICY_VIOLATION);
    }
}
