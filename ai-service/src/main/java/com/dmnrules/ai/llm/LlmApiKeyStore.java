package com.dmnrules.ai.llm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Provider API keys entered by an admin in the console. When {@code LLM_KEY_ENCRYPTION_SECRET} is
 * set they are stored AES-GCM encrypted in Postgres and survive restarts; without it they are held
 * in memory only and must be re-entered after a restart. Plaintext keys never leave this class
 * except to build a provider client — no getter returns them to an API, and they are never logged.
 */
@Component
public class LlmApiKeyStore {

    private static final Logger log = LoggerFactory.getLogger(LlmApiKeyStore.class);
    /** Printable ASCII, no spaces: every provider's keys fit, and pasted whitespace is caught early. */
    private static final Pattern KEY_FORMAT = Pattern.compile("[\\x21-\\x7E]{8,512}");

    /** What the console may know about a stored key: never the key itself. */
    public record KeyInfo(String hint, String updatedBy, Instant updatedAt) {
    }

    private record Entry(String key, KeyInfo info) {
    }

    private final LlmApiKeyRepository repository;
    private final ApiKeyCipher cipher;
    private final Map<LlmProvider, Entry> keys = new ConcurrentHashMap<>();

    @Autowired
    public LlmApiKeyStore(LlmApiKeyRepository repository,
            @Value("${rules-ai.key-encryption-secret:}") String encryptionSecret) {
        this(repository, encryptionSecret == null || encryptionSecret.isBlank() ? null : new ApiKeyCipher(encryptionSecret));
        if (cipher == null) {
            log.warn("LLM_KEY_ENCRYPTION_SECRET is not set: API keys entered in the admin console are kept in "
                    + "memory only and must be entered again after a restart");
        }
    }

    LlmApiKeyStore(LlmApiKeyRepository repository, ApiKeyCipher cipher) {
        this.repository = repository;
        this.cipher = cipher;
        if (repository != null && cipher != null) {
            loadStored();
        }
    }

    /** For tests: nothing persisted, nothing audited. */
    static LlmApiKeyStore inMemory() {
        return new LlmApiKeyStore(null, (ApiKeyCipher) null);
    }

    private void loadStored() {
        for (LlmApiKeyRepository.Row row : repository.findAll()) {
            Optional<LlmProvider> provider = LlmProvider.fromId(row.provider());
            if (provider.isEmpty()) {
                continue;
            }
            try {
                String key = cipher.decrypt(provider.get(), row.ciphertext());
                keys.put(provider.get(), new Entry(key, new KeyInfo(row.keyHint(), row.updatedBy(), row.updatedAt())));
            } catch (GeneralSecurityException e) {
                // The secret was rotated or the row altered. Treat the key as absent; the admin re-enters it.
                log.warn("Stored API key for {} could not be decrypted (was LLM_KEY_ENCRYPTION_SECRET changed?); ignoring it",
                        provider.get().id());
            }
        }
    }

    public boolean persistent() {
        return cipher != null;
    }

    Optional<String> key(LlmProvider provider) {
        return Optional.ofNullable(keys.get(provider)).map(Entry::key);
    }

    public Optional<KeyInfo> info(LlmProvider provider) {
        return Optional.ofNullable(keys.get(provider)).map(Entry::info);
    }

    static String normalize(String apiKey) {
        String trimmed = apiKey == null ? "" : apiKey.trim();
        if (!KEY_FORMAT.matcher(trimmed).matches()) {
            throw new InvalidLlmSettingsException(
                    "API key must be 8–512 characters with no spaces. Paste the key exactly as the provider shows it.");
        }
        return trimmed;
    }

    static String hint(String key) {
        return "…" + key.substring(key.length() - 4);
    }

    void put(LlmProvider provider, String apiKey, String actor, Instant at) {
        String key = normalize(apiKey);
        KeyInfo info = new KeyInfo(hint(key), actor, at);
        if (repository != null) {
            if (cipher != null) {
                repository.upsert(provider, cipher.encrypt(provider, key), info.hint(), actor, at);
            } else {
                repository.auditOnly(provider, "SET", info.hint(), actor, at);
            }
        }
        keys.put(provider, new Entry(key, info));
    }

    void remove(LlmProvider provider, String actor, Instant at) {
        if (repository != null) {
            if (cipher != null) {
                repository.delete(provider, actor, at);
            } else {
                repository.auditOnly(provider, "REMOVED", null, actor, at);
            }
        }
        keys.remove(provider);
    }
}
