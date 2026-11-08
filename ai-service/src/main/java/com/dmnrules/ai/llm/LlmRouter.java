package com.dmnrules.ai.llm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Holds the active LLM and swaps it when an admin saves new settings — no restart, and requests
 * already streaming keep the client they started with. Before any admin change the provider comes
 * from {@code AI_PROVIDER}/{@code AI_MODEL}; after one, from {@code ai_llm_settings}. The API key
 * is the one an admin entered in the console for that provider ({@link LlmApiKeyStore}), else its env var.
 */
@Service
public class LlmRouter {

    private static final Logger log = LoggerFactory.getLogger(LlmRouter.class);
    private static final Pattern MODEL_NAME = Pattern.compile("[A-Za-z0-9._:/@-]{1,200}");
    // Generous: a self-hosted model's first request includes loading it into memory (~30s seen locally).
    private static final Duration TEST_TIMEOUT = Duration.ofSeconds(60);

    private record Active(LlmSettings settings, ChatClient client) {
    }

    private final LlmClientFactory factory;
    private final LlmApiKeyStore keys;
    private final LlmSettingsRepository repository;
    private final Clock clock;
    private final AtomicReference<Active> active = new AtomicReference<>();

    @Autowired
    public LlmRouter(LlmClientFactory factory, LlmApiKeyStore keys, LlmSettingsRepository repository,
            @Value("${rules-ai.provider:anthropic}") String envProvider,
            @Value("${rules-ai.model:}") String envModel) {
        this(factory, keys, repository, envProvider, envModel, Clock.systemUTC());
    }

    LlmRouter(LlmClientFactory factory, LlmApiKeyStore keys, LlmSettingsRepository repository, String envProvider,
            String envModel, Clock clock) {
        this.factory = factory;
        this.keys = keys;
        this.repository = repository;
        this.clock = clock;
        LlmSettings initial = repository.load().orElseGet(() -> envDefaults(envProvider, envModel));
        active.set(new Active(initial, factory.create(initial, resolveKey(initial.provider()))));
        log.info("LLM provider: {} / {}", initial.provider().id(), initial.model());
    }

    static LlmSettings envDefaults(String envProvider, String envModel) {
        LlmProvider provider = LlmProvider.fromId(envProvider).orElseGet(() -> {
            if (envProvider != null && !envProvider.isBlank()) {
                log.warn("Unknown AI_PROVIDER '{}', falling back to anthropic", envProvider);
            }
            return LlmProvider.ANTHROPIC;
        });
        String model = envModel == null || envModel.isBlank() ? provider.defaultModel() : envModel.trim();
        return new LlmSettings(provider, model, null, null, null);
    }

    public ChatClient chatClient() {
        return active.get().client();
    }

    public LlmSettings current() {
        return active.get().settings();
    }

    public LlmClientFactory factory() {
        return factory;
    }

    public LlmApiKeyStore keys() {
        return keys;
    }

    /** Where this provider's key comes from: the admin console, the server environment, or nowhere. */
    public enum KeySource { CONSOLE, ENVIRONMENT, NONE }

    public KeySource keySource(LlmProvider provider) {
        if (!provider.requiresApiKey()) {
            return KeySource.NONE;
        }
        if (keys.key(provider).isPresent()) {
            return KeySource.CONSOLE;
        }
        return factory.hasEnvKey(provider) ? KeySource.ENVIRONMENT : KeySource.NONE;
    }

    public boolean isKeyAvailable(LlmProvider provider) {
        return !provider.requiresApiKey() || keySource(provider) != KeySource.NONE;
    }

    /** A key entered in the console wins over the env var. Null for Ollama or when neither exists. */
    String resolveKey(LlmProvider provider) {
        if (!provider.requiresApiKey()) {
            return null;
        }
        return keys.key(provider).orElseGet(() -> factory.envKey(provider));
    }

    /** {@link #update(LlmProvider, String, String, String, String)} keeping the provider's current key. */
    public LlmSettings update(LlmProvider provider, String model, String baseUrl, String actor) {
        return update(provider, model, baseUrl, null, actor);
    }

    /**
     * Validates, persists (with an audit row) and activates new settings. A non-blank {@code apiKey}
     * is stored for the provider (replacing any earlier console key); blank keeps the current one.
     * Ollama takes no key, so one sent with it is ignored.
     */
    public synchronized LlmSettings update(LlmProvider provider, String model, String baseUrl, String apiKey,
            String actor) {
        String newKey = blank(apiKey) || provider == null || !provider.requiresApiKey()
                ? null : LlmApiKeyStore.normalize(apiKey);
        Instant now = clock.instant();
        LlmSettings candidate = validate(provider, model, baseUrl, newKey != null).withAudit(actor, now);
        ChatClient client = factory.create(candidate, newKey != null ? newKey : resolveKey(provider));
        LlmSettings previous = current();
        if (newKey != null) {
            keys.put(provider, newKey, actor, now);
        }
        repository.save(candidate, previous, newKey != null);
        active.set(new Active(candidate, client));
        log.info("LLM provider changed by {}: {} / {} -> {} / {}{}", actor, previous.provider().id(), previous.model(),
                candidate.provider().id(), candidate.model(), newKey != null ? " (new API key)" : "");
        return candidate;
    }

    /**
     * Forgets the console key for a provider, falling back to its env var if there is one. Refused
     * for the active provider when nothing would be left to call it with.
     */
    public synchronized void removeKey(LlmProvider provider, String actor) {
        if (!provider.requiresApiKey() || keys.key(provider).isEmpty()) {
            throw new InvalidLlmSettingsException("No API key for " + provider.label() + " was entered in the console.");
        }
        Active current = active.get();
        boolean isActive = current.settings().provider() == provider;
        if (isActive && !factory.hasEnvKey(provider)) {
            throw new InvalidLlmSettingsException(provider.label()
                    + " is the active provider and has no server key to fall back to. Switch to another provider first.");
        }
        keys.remove(provider, actor, clock.instant());
        if (isActive) {
            active.set(new Active(current.settings(), factory.create(current.settings(), resolveKey(provider))));
        }
        log.info("API key for {} removed by {}", provider.id(), actor);
    }

    public record TestResult(boolean ok, long latencyMs, String reply, String error) {
    }

    public TestResult test(LlmProvider provider, String model, String baseUrl) {
        return test(provider, model, baseUrl, null);
    }

    /** Sends one tiny prompt with candidate settings (and key, if given), without storing or activating them. */
    public TestResult test(LlmProvider provider, String model, String baseUrl, String apiKey) {
        String candidateKey = blank(apiKey) || provider == null || !provider.requiresApiKey()
                ? null : LlmApiKeyStore.normalize(apiKey);
        LlmSettings candidate = validate(provider, model, baseUrl, candidateKey != null);
        String key = candidateKey != null ? candidateKey : resolveKey(provider);
        long start = System.nanoTime();
        try {
            String reply = CompletableFuture
                    .supplyAsync(() -> factory.create(candidate, key, LlmClientFactory.Purpose.CONNECTION_TEST).prompt()
                            .user("Reply with the single word OK.").call().content())
                    .get(TEST_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            return new TestResult(true, elapsedMs(start), truncate(reply), null);
        } catch (TimeoutException e) {
            return new TestResult(false, elapsedMs(start), null, "No response within " + TEST_TIMEOUT.toSeconds() + "s");
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            return new TestResult(false, elapsedMs(start), null, truncate(describeProviderError(cause)));
        }
    }

    LlmSettings validate(LlmProvider provider, String model, String baseUrl) {
        return validate(provider, model, baseUrl, false);
    }

    LlmSettings validate(LlmProvider provider, String model, String baseUrl, boolean keySupplied) {
        if (provider == null) {
            throw new InvalidLlmSettingsException("Choose a provider.");
        }
        String trimmedModel = model == null ? "" : model.trim();
        if (!MODEL_NAME.matcher(trimmedModel).matches()) {
            throw new InvalidLlmSettingsException("Model name is required and may only contain letters, digits and . _ : / @ -");
        }
        if (provider.requiresApiKey() && !keySupplied && !isKeyAvailable(provider)) {
            throw new InvalidLlmSettingsException("No API key for " + provider.label()
                    + " is configured. Enter your API key, or set " + LlmClientFactory.apiKeyEnvVar(provider)
                    + " on the server.");
        }
        String normalizedUrl = null;
        if (baseUrl != null && !baseUrl.isBlank()) {
            if (!provider.supportsBaseUrl()) {
                throw new InvalidLlmSettingsException(provider.label() + " does not take a custom base URL.");
            }
            normalizedUrl = baseUrl.trim().replaceAll("/+$", "");
            try {
                URI uri = URI.create(normalizedUrl);
                if (!("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) || uri.getHost() == null) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException e) {
                throw new InvalidLlmSettingsException("Base URL must be an http(s) URL, e.g. http://ollama:11434");
            }
        }
        return new LlmSettings(provider, trimmedModel, normalizedUrl, null, null);
    }

    private static final Pattern STATUS = Pattern.compile("^(\\d{3})\\b");
    private static final Pattern JSON_MESSAGE = Pattern.compile("\"message\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    /**
     * Turns a provider error such as {@code 503 - [{"error": {"message": "This model is ... "}}]}
     * into {@code "HTTP 503: This model is ..."}, with a hint for the statuses an admin can act on.
     * Falls back to the raw message when it is not in that shape.
     */
    static String describeProviderError(Throwable error) {
        String raw = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage().strip();
        Matcher status = STATUS.matcher(raw);
        Matcher message = JSON_MESSAGE.matcher(raw);
        if (!status.find() || !message.find()) {
            return raw;
        }
        int code = Integer.parseInt(status.group(1));
        String text = message.group(1).replace("\\n", " ").replace("\\\"", "\"");
        String hint = switch (code) {
            case 401, 403 -> " Check the API key.";
            case 404 -> " Check the model name.";
            case 429 -> " Rate limit or quota reached on the provider account.";
            case 500, 502, 503, 504 -> " The provider is having trouble; try again shortly or pick another model.";
            default -> "";
        };
        return "HTTP " + code + ": " + text + hint;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }
}
