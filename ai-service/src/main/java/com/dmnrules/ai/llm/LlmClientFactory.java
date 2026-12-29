package com.dmnrules.ai.llm;

import com.dmnrules.ai.llm.cost.LlmUsageMeter;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.anthropic.api.AnthropicApi;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.function.BiFunction;

/**
 * Builds a {@link ChatClient} for a given provider/model/base URL and API key. Holds the keys
 * from env vars (the fallback when no key was entered in the admin console, see
 * {@link LlmApiKeyStore}); neither kind is ever returned by the admin API, only whether one exists.
 * Every model it builds is metered by {@link LlmUsageMeter}, so the monthly budget sees each
 * provider call, including tool-calling rounds.
 *
 * <p>Retries and timeouts are bounded. Spring AI's default retries a transient error (429/5xx, e.g.
 * Gemini's 503 "high demand") up to 10 times with waits growing to 3 minutes, and the HTTP client
 * has no read timeout, so an overloaded provider made a request hang for minutes with no message.
 * {@link Purpose#CHAT} retries twice (1s, 2s); {@link Purpose#CONNECTION_TEST} never retries, so the
 * admin sees the provider's own error within seconds.
 */
@Component
public class LlmClientFactory {

    static final String GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/openai";
    /** Per-call output cap on every provider, so one runaway reply cannot blow the budget. */
    static final int MAX_OUTPUT_TOKENS = 4096;
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);

    /** What a client is for; decides its retry policy and read timeout. */
    public enum Purpose {
        /** Ask Bob: a couple of quick retries; long replies (up to 4,096 tokens) may take a while. */
        CHAT(3, Duration.ofSeconds(120)),
        /** Admin "Test connection": one attempt, and it must finish inside the router's 60s limit. */
        CONNECTION_TEST(1, Duration.ofSeconds(55));

        final int maxAttempts;
        final Duration readTimeout;

        Purpose(int maxAttempts, Duration readTimeout) {
            this.maxAttempts = maxAttempts;
            this.readTimeout = readTimeout;
        }
    }

    private final String anthropicApiKey;
    private final String openAiApiKey;
    private final String geminiApiKey;
    private final String ollamaDefaultBaseUrl;
    private final BiFunction<LlmProvider, String, ObservationRegistry> observations;

    @Autowired
    public LlmClientFactory(
            @Value("${spring.ai.anthropic.api-key:}") String anthropicApiKey,
            @Value("${rules-ai.providers.openai.api-key:}") String openAiApiKey,
            @Value("${rules-ai.providers.gemini.api-key:}") String geminiApiKey,
            @Value("${rules-ai.providers.ollama.base-url:http://localhost:11434}") String ollamaDefaultBaseUrl,
            LlmUsageMeter meter) {
        this(anthropicApiKey, openAiApiKey, geminiApiKey, ollamaDefaultBaseUrl, meter::registryFor);
    }

    LlmClientFactory(String anthropicApiKey, String openAiApiKey, String geminiApiKey, String ollamaDefaultBaseUrl,
            BiFunction<LlmProvider, String, ObservationRegistry> observations) {
        this.anthropicApiKey = anthropicApiKey;
        this.openAiApiKey = openAiApiKey;
        this.geminiApiKey = geminiApiKey;
        this.ollamaDefaultBaseUrl = ollamaDefaultBaseUrl;
        this.observations = observations;
    }

    /** For tests: a factory whose models are not metered. */
    static LlmClientFactory unmetered(String anthropicApiKey, String openAiApiKey, String geminiApiKey,
            String ollamaDefaultBaseUrl) {
        return new LlmClientFactory(anthropicApiKey, openAiApiKey, geminiApiKey, ollamaDefaultBaseUrl,
                (p, m) -> ObservationRegistry.NOOP);
    }

    /** Whether this provider has a key in the server environment (or needs none). */
    public boolean hasEnvKey(LlmProvider provider) {
        return !provider.requiresApiKey() || envKey(provider) != null;
    }

    /** The provider's env-var key, or null when it is unset or the provider takes none. */
    String envKey(LlmProvider provider) {
        String key = switch (provider) {
            case ANTHROPIC -> anthropicApiKey;
            case OPENAI -> openAiApiKey;
            case GEMINI -> geminiApiKey;
            case OLLAMA -> null;
        };
        return notBlank(key) ? key : null;
    }

    /** Name of the env var holding this provider's key (shown in the console), or null if none is needed. */
    public static String apiKeyEnvVar(LlmProvider provider) {
        return switch (provider) {
            case ANTHROPIC -> "ANTHROPIC_API_KEY";
            case OPENAI -> "OPENAI_API_KEY";
            case GEMINI -> "GEMINI_API_KEY";
            case OLLAMA -> null;
        };
    }

    /** What an empty base URL means for this provider (shown as a placeholder in the console). */
    public String defaultBaseUrl(LlmProvider provider) {
        return switch (provider) {
            case ANTHROPIC -> "https://api.anthropic.com";
            case OPENAI -> "https://api.openai.com";
            case GEMINI -> GEMINI_BASE_URL;
            case OLLAMA -> ollamaDefaultBaseUrl;
        };
    }

    /** A client using the env-var key. */
    public ChatClient create(LlmSettings settings) {
        return create(settings, envKey(settings.provider()));
    }

    /** A chat client using {@code apiKey} (ignored by Ollama). A null key yields a client that gets 401s. */
    public ChatClient create(LlmSettings settings, String apiKey) {
        return create(settings, apiKey, Purpose.CHAT);
    }

    public ChatClient create(LlmSettings settings, String apiKey, Purpose purpose) {
        return ChatClient.create(chatModel(settings, apiKey, purpose));
    }

    ChatModel chatModel(LlmSettings settings, String apiKey) {
        return chatModel(settings, apiKey, Purpose.CHAT);
    }

    ChatModel chatModel(LlmSettings settings, String apiKey, Purpose purpose) {
        String baseUrl = notBlank(settings.baseUrl()) ? settings.baseUrl() : defaultBaseUrl(settings.provider());
        ObservationRegistry registry = observations.apply(settings.provider(), settings.model());
        RestClient.Builder http = restClient(purpose);
        RetryTemplate retry = retryTemplate(purpose);
        return switch (settings.provider()) {
            case ANTHROPIC -> AnthropicChatModel.builder()
                    .anthropicApi(AnthropicApi.builder().baseUrl(baseUrl).apiKey(keyOrPlaceholder(apiKey))
                            .restClientBuilder(http).build())
                    .defaultOptions(AnthropicChatOptions.builder().model(settings.model()).maxTokens(MAX_OUTPUT_TOKENS).build())
                    .retryTemplate(retry)
                    .observationRegistry(registry)
                    .build();
            // streamUsage asks for token counts on streamed replies; without it OpenAI sends none.
            case OPENAI -> OpenAiChatModel.builder()
                    .openAiApi(OpenAiApi.builder().baseUrl(baseUrl).apiKey(keyOrPlaceholder(apiKey))
                            .restClientBuilder(http).build())
                    .defaultOptions(OpenAiChatOptions.builder().model(settings.model())
                            .maxTokens(MAX_OUTPUT_TOKENS).streamUsage(true).build())
                    .retryTemplate(retry)
                    .observationRegistry(registry)
                    .build();
            // Gemini's OpenAI-compatible API lives at .../v1beta/openai/chat/completions (no /v1 segment).
            case GEMINI -> OpenAiChatModel.builder()
                    .openAiApi(OpenAiApi.builder().baseUrl(baseUrl).completionsPath("/chat/completions")
                            .apiKey(keyOrPlaceholder(apiKey)).restClientBuilder(http).build())
                    .defaultOptions(OpenAiChatOptions.builder().model(settings.model())
                            .maxTokens(MAX_OUTPUT_TOKENS).streamUsage(true).build())
                    .retryTemplate(retry)
                    .observationRegistry(registry)
                    .build();
            case OLLAMA -> OllamaChatModel.builder()
                    .ollamaApi(OllamaApi.builder().baseUrl(baseUrl).restClientBuilder(http).build())
                    .defaultOptions(OllamaChatOptions.builder().model(settings.model()).build())
                    .retryTemplate(retry)
                    .observationRegistry(registry)
                    .build();
        };
    }

    /** Blocking calls (tests, tool-calling rounds) get connect and read timeouts. */
    static RestClient.Builder restClient(Purpose purpose) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
        requests.setReadTimeout(purpose.readTimeout);
        return RestClient.builder().requestFactory(requests);
    }

    /** Retries only transient failures (429, 5xx, connection errors), with short exponential backoff. */
    static RetryTemplate retryTemplate(Purpose purpose) {
        return RetryTemplate.builder()
                .maxAttempts(purpose.maxAttempts)
                .retryOn(TransientAiException.class)
                .retryOn(ResourceAccessException.class)
                .exponentialBackoff(Duration.ofSeconds(1), 2, Duration.ofSeconds(4))
                .build();
    }

    /**
     * The API clients reject an empty key at construction. Starting without a key must still work
     * (everything but chat is usable), so a placeholder is used and the provider returns 401 on use.
     */
    private static String keyOrPlaceholder(String key) {
        return notBlank(key) ? key : "not-configured";
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
