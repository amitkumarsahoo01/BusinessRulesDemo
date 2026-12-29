package com.dmnrules.ai.llm;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * An overloaded provider (Gemini's 503 "high demand") must fail fast with its own message: no
 * retries for "Test connection", and only a bounded few for chat, instead of Spring AI's default
 * of 10 attempts with waits growing to minutes.
 */
class LlmRetryTest {

    private static final String OVERLOADED = """
            [{
              "error": {
                "code": 503,
                "message": "This model is currently experiencing high demand. Spikes in demand are usually temporary. Please try again later.",
                "status": "UNAVAILABLE"
              }
            }]
            """;

    private HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();
    private String baseUrl;

    @BeforeEach
    void startStub() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] body = OVERLOADED.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(503, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopStub() {
        server.stop(0);
    }

    @Test
    void connectionTestDoesNotRetryAndShowsTheProvidersMessage() {
        LlmSettingsRepository repository = mock(LlmSettingsRepository.class);
        when(repository.load()).thenReturn(Optional.empty());
        LlmRouter router = new LlmRouter(LlmClientFactory.unmetered("key", "", "", "http://ollama:11434"),
                LlmApiKeyStore.inMemory(), repository, "anthropic", "", Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));

        LlmRouter.TestResult result = router.test(LlmProvider.OPENAI, "gemini-3.8-flash", baseUrl, "sk-test-key-0000");

        assertThat(result.ok()).isFalse();
        assertThat(requests).hasValue(1);
        assertThat(result.latencyMs()).isLessThan(10_000);
        assertThat(result.error())
                .startsWith("HTTP 503: This model is currently experiencing high demand.")
                .contains("try again shortly");
    }

    @Test
    void chatRetriesTransientErrorsOnlyAFewTimes() {
        LlmClientFactory factory = LlmClientFactory.unmetered("", "sk-test-key-0000", "", "http://ollama:11434");
        var client = factory.create(new LlmSettings(LlmProvider.OPENAI, "gpt-4o", baseUrl, null, null), "sk-test-key-0000");

        long start = System.nanoTime();
        assertThatThrownBy(() -> client.prompt().user("hi").call().content()).hasMessageContaining("503");

        assertThat(requests).hasValue(3);
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(15_000);
    }

    @Test
    void describesProviderErrorsReadablyAndLeavesOthersAlone() {
        assertThat(LlmRouter.describeProviderError(new RuntimeException(
                "404 - [{\"error\": {\"code\": 404, \"message\": \"models/x is not found\"}}]")))
                .isEqualTo("HTTP 404: models/x is not found Check the model name.");
        assertThat(LlmRouter.describeProviderError(new RuntimeException(
                "401 - {\"error\": {\"message\": \"Incorrect API key provided: sk-***1234.\"}}")))
                .startsWith("HTTP 401: Incorrect API key provided").endsWith("Check the API key.");
        assertThat(LlmRouter.describeProviderError(new RuntimeException("Connection refused")))
                .isEqualTo("Connection refused");
    }
}
