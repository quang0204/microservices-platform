package com.demo.gateway.config;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.timelimiter.TimeLimiterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "GATEWAY_INTERNAL_SECRET=test-gateway-internal-secret-32-chars-minimum"
        }
)
@ActiveProfiles("test")
class GatewayConfigurationIntegrationTest {

    @Autowired
    private RouteLocator routeLocator;

    @Autowired
    private CircuitBreakerRegistry circuitBreakerRegistry;

    @Autowired
    private TimeLimiterRegistry timeLimiterRegistry;

    @LocalServerPort
    private int port;

    private WebTestClient webTestClient;

    @BeforeEach
    void setUpClient() {
        this.webTestClient = WebTestClient.bindToServer()
                .baseUrl("http://localhost:" + port)
                .build();
    }

    @MockitoBean
    private ReactiveJwtDecoder reactiveJwtDecoder;

    @MockitoBean
    private ReactiveStringRedisTemplate reactiveStringRedisTemplate;

    @Test
    void allNineRoutesAreLoadedWithExpectedOrderAndNoDuplicates() {
        List<Route> routes = routeLocator.getRoutes().collectList().block();
        assertNotNull(routes);

        Map<String, Route> byId = routes.stream()
                .collect(Collectors.toMap(Route::getId, Function.identity()));

        List<String> expectedIds = List.of(
                "auth-service-route",
                "identity-admin-route",
                "document-service-route",
                "leave-service-route",
                "excel-schedule-route",
                "notification-service-route",
                "notification-websocket-route",
                "backend-websocket-route",
                "swagger-docs-route"
        );
        for (String id : expectedIds) {
            assertTrue(byId.containsKey(id), "Missing expected gateway route: " + id);
        }

        // Specific WebSocket route (/ws/notifications/**) must match BEFORE generic (/ws/**)
        assertTrue(byId.get("notification-websocket-route").getOrder()
                        < byId.get("backend-websocket-route").getOrder(),
                "notification-websocket-route must have higher priority than backend-websocket-route");
    }

    @Test
    void resilience4jCircuitBreakersAndTimeLimitersBindAccurately() {
        assertEquals(Duration.ofSeconds(8),
                timeLimiterRegistry.timeLimiter("authServiceCb").getTimeLimiterConfig().getTimeoutDuration());
        assertEquals(Duration.ofSeconds(10),
                timeLimiterRegistry.timeLimiter("documentServiceCb").getTimeLimiterConfig().getTimeoutDuration());
        assertEquals(Duration.ofSeconds(30),
                timeLimiterRegistry.timeLimiter("excelServiceCb").getTimeLimiterConfig().getTimeoutDuration());
        assertEquals(Duration.ofSeconds(12),
                timeLimiterRegistry.timeLimiter("identityServiceCb").getTimeLimiterConfig().getTimeoutDuration());
        assertEquals(Duration.ofSeconds(12),
                timeLimiterRegistry.timeLimiter("leaveServiceCb").getTimeLimiterConfig().getTimeoutDuration());
        assertEquals(Duration.ofSeconds(12),
                timeLimiterRegistry.timeLimiter("notificationServiceCb").getTimeLimiterConfig().getTimeoutDuration());

        assertEquals(10, circuitBreakerRegistry.circuitBreaker("authServiceCb").getCircuitBreakerConfig().getSlidingWindowSize());
        assertEquals(20, circuitBreakerRegistry.circuitBreaker("documentServiceCb").getCircuitBreakerConfig().getSlidingWindowSize());
        assertEquals(50.0f, circuitBreakerRegistry.circuitBreaker("documentServiceCb").getCircuitBreakerConfig().getFailureRateThreshold());
    }

    @Test
    void fallbackEndpointReturns503JsonWithoutAuth() {
        webTestClient.get()
                .uri("/fallback/document-service")
                .exchange()
                .expectStatus().isEqualTo(503)
                .expectBody()
                .jsonPath("$.status").isEqualTo(503)
                .jsonPath("$.service").isEqualTo("document-service");
    }

    @Test
    void swaggerAndProtectedActuatorRequireAuthInTestProfileWhileHealthInfoRemainPublic() {
        // Swagger is fail-safe (swagger-public=false in test/prod)
        webTestClient.get()
                .uri("/swagger-ui.html")
                .exchange()
                .expectStatus().isUnauthorized();

        // /actuator/prometheus is protected by ADMIN role
        webTestClient.get()
                .uri("/actuator/prometheus")
                .exchange()
                .expectStatus().isUnauthorized();

        // /actuator/info is public
        webTestClient.get()
                .uri("/actuator/info")
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void corsAllowsConfiguredOriginAndRejectsDisallowedOrigin() {
        webTestClient.options()
                .uri("/api/v1/documents/123")
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .exchange()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000")
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");

        webTestClient.options()
                .uri("/api/v1/documents/123")
                .header(HttpHeaders.ORIGIN, "https://evil.example.com")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .exchange()
                .expectStatus().isForbidden();
    }
}
