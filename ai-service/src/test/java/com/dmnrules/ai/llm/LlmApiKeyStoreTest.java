package com.dmnrules.ai.llm;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LlmApiKeyStoreTest {

    private static final Instant NOW = Instant.parse("2026-11-08T09:00:00Z");
    private static final String SECRET = "a-long-test-encryption-secret";

    private final LlmApiKeyRepository repository = mock(LlmApiKeyRepository.class);

    @Test
    void cipherRoundTripsAndNeverStoresPlaintext() throws Exception {
        ApiKeyCipher cipher = new ApiKeyCipher(SECRET);
        byte[] sealed = cipher.encrypt(LlmProvider.OPENAI, "sk-secret-value-1234");

        assertThat(new String(sealed, StandardCharsets.ISO_8859_1)).doesNotContain("sk-secret");
        assertThat(cipher.decrypt(LlmProvider.OPENAI, sealed)).isEqualTo("sk-secret-value-1234");
        // Fresh IV each time.
        assertThat(cipher.encrypt(LlmProvider.OPENAI, "sk-secret-value-1234")).isNotEqualTo(sealed);
    }

    @Test
    void cipherRejectsWrongSecretAndAnotherProvidersRow() {
        byte[] sealed = new ApiKeyCipher(SECRET).encrypt(LlmProvider.OPENAI, "sk-secret-value-1234");

        assertThatThrownBy(() -> new ApiKeyCipher("a-different-secret-entirely").decrypt(LlmProvider.OPENAI, sealed))
                .isInstanceOf(GeneralSecurityException.class);
        assertThatThrownBy(() -> new ApiKeyCipher(SECRET).decrypt(LlmProvider.GEMINI, sealed))
                .isInstanceOf(GeneralSecurityException.class);
        assertThatThrownBy(() -> new ApiKeyCipher("short")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void persistsEncryptedAndReloadsOnStart() {
        when(repository.findAll()).thenReturn(List.of());
        LlmApiKeyStore store = new LlmApiKeyStore(repository, SECRET);
        store.put(LlmProvider.GEMINI, "AIza-gemini-key-5678", "admin", NOW);

        ArgumentCaptor<byte[]> sealed = ArgumentCaptor.forClass(byte[].class);
        verify(repository).upsert(eq(LlmProvider.GEMINI), sealed.capture(), eq("…5678"), eq("admin"), eq(NOW));
        assertThat(store.persistent()).isTrue();

        when(repository.findAll()).thenReturn(List.of(
                new LlmApiKeyRepository.Row("gemini", sealed.getValue(), "…5678", "admin", NOW)));
        LlmApiKeyStore restarted = new LlmApiKeyStore(repository, SECRET);
        assertThat(restarted.key(LlmProvider.GEMINI)).contains("AIza-gemini-key-5678");
        assertThat(restarted.info(LlmProvider.GEMINI)).hasValueSatisfying(i -> assertThat(i.hint()).isEqualTo("…5678"));
    }

    @Test
    void ignoresRowsItCannotDecrypt() {
        byte[] sealed = new ApiKeyCipher("the-old-secret-before-rotation").encrypt(LlmProvider.OPENAI, "sk-old-key-0000");
        when(repository.findAll()).thenReturn(List.of(new LlmApiKeyRepository.Row("openai", sealed, "…0000", "admin", NOW)));

        assertThat(new LlmApiKeyStore(repository, SECRET).key(LlmProvider.OPENAI)).isEmpty();
    }

    @Test
    void withoutASecretKeysStayInMemoryButAreStillAudited() {
        LlmApiKeyStore store = new LlmApiKeyStore(repository, "");
        store.put(LlmProvider.OPENAI, "sk-memory-only-1111", "admin", NOW);

        assertThat(store.persistent()).isFalse();
        assertThat(store.key(LlmProvider.OPENAI)).contains("sk-memory-only-1111");
        verify(repository, never()).upsert(any(), any(), anyString(), anyString(), any());
        verify(repository).auditOnly(LlmProvider.OPENAI, "SET", "…1111", "admin", NOW);

        store.remove(LlmProvider.OPENAI, "admin", NOW);
        assertThat(store.key(LlmProvider.OPENAI)).isEmpty();
        verify(repository).auditOnly(LlmProvider.OPENAI, "REMOVED", null, "admin", NOW);
    }
}
