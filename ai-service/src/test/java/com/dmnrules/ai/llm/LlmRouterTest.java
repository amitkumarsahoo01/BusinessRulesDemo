package com.dmnrules.ai.llm;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LlmRouterTest {

    private static final Instant NOW = Instant.parse("2026-11-07T10:00:00Z");

    private final LlmSettingsRepository repository = mock(LlmSettingsRepository.class);
    private final LlmApiKeyStore keys = LlmApiKeyStore.inMemory();

    private LlmRouter router(String anthropicKey, String openAiKey) {
        return new LlmRouter(LlmClientFactory.unmetered(anthropicKey, openAiKey, "", "http://ollama:11434"), keys,
                repository, "anthropic", "", Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void startsFromEnvDefaultsWhenNothingIsStored() {
        when(repository.load()).thenReturn(Optional.empty());
        LlmRouter router = router("key", "");

        assertThat(router.current().provider()).isEqualTo(LlmProvider.ANTHROPIC);
        assertThat(router.current().model()).isEqualTo(LlmProvider.ANTHROPIC.defaultModel());
        assertThat(router.chatClient()).isNotNull();
    }

    @Test
    void storedSettingsWinOverEnvDefaults() {
        when(repository.load()).thenReturn(Optional.of(
                new LlmSettings(LlmProvider.OLLAMA, "qwen2.5", "http://gpu-box:11434", "admin", NOW)));
        assertThat(router("key", "").current().provider()).isEqualTo(LlmProvider.OLLAMA);
    }

    @Test
    void envDefaultsFallBackToAnthropicForUnknownProvider() {
        assertThat(LlmRouter.envDefaults("watsonx", "").provider()).isEqualTo(LlmProvider.ANTHROPIC);
        assertThat(LlmRouter.envDefaults("OpenAI", "gpt-4o").model()).isEqualTo("gpt-4o");
    }

    @Test
    void updateSwapsTheActiveClientAndAuditsTheChange() {
        when(repository.load()).thenReturn(Optional.empty());
        LlmRouter router = router("key", "");
        var before = router.chatClient();

        router.update(LlmProvider.OLLAMA, " llama3.1 ", "http://ollama:11434/", "admin");

        assertThat(router.current().provider()).isEqualTo(LlmProvider.OLLAMA);
        assertThat(router.current().model()).isEqualTo("llama3.1");
        assertThat(router.current().baseUrl()).isEqualTo("http://ollama:11434");
        assertThat(router.current().updatedBy()).isEqualTo("admin");
        assertThat(router.chatClient()).isNotSameAs(before);

        ArgumentCaptor<LlmSettings> previous = ArgumentCaptor.forClass(LlmSettings.class);
        verify(repository).save(any(LlmSettings.class), previous.capture(), eq(false));
        assertThat(previous.getValue().provider()).isEqualTo(LlmProvider.ANTHROPIC);
    }

    @Test
    void rejectsProviderWhoseKeyIsNotConfiguredAndKeepsCurrentOne() {
        when(repository.load()).thenReturn(Optional.empty());
        LlmRouter router = router("key", "");

        assertThatThrownBy(() -> router.update(LlmProvider.OPENAI, "gpt-4o", null, "admin"))
                .isInstanceOf(InvalidLlmSettingsException.class)
                .hasMessageContaining("No API key for OpenAI")
                .hasMessageContaining("OPENAI_API_KEY");
        assertThat(router.current().provider()).isEqualTo(LlmProvider.ANTHROPIC);
        verify(repository, never()).save(any(), any(), anyBoolean());
    }

    @Test
    void rejectsBadModelNamesAndBaseUrls() {
        when(repository.load()).thenReturn(Optional.empty());
        LlmRouter router = router("key", "key");

        assertThatThrownBy(() -> router.validate(LlmProvider.OPENAI, "", null))
                .isInstanceOf(InvalidLlmSettingsException.class);
        assertThatThrownBy(() -> router.validate(LlmProvider.OPENAI, "gpt 4o; drop table", null))
                .isInstanceOf(InvalidLlmSettingsException.class);
        assertThatThrownBy(() -> router.validate(LlmProvider.OLLAMA, "llama3.1", "file:///etc/passwd"))
                .isInstanceOf(InvalidLlmSettingsException.class);
        assertThatThrownBy(() -> router.validate(LlmProvider.ANTHROPIC, "claude-sonnet-5-5", "http://proxy"))
                .isInstanceOf(InvalidLlmSettingsException.class)
                .hasMessageContaining("does not take a custom base URL");
        assertThat(router.validate(LlmProvider.OPENAI, "gpt-4o", "https://my-gateway.example.com/").baseUrl())
                .isEqualTo("https://my-gateway.example.com");
    }

    @Test
    void geminiNeedsItsOwnKeyAndTakesNoBaseUrl() {
        when(repository.load()).thenReturn(Optional.empty());
        LlmRouter withoutKey = router("key", "key");
        assertThatThrownBy(() -> withoutKey.validate(LlmProvider.GEMINI, "gemini-2.5-flash", null))
                .isInstanceOf(InvalidLlmSettingsException.class)
                .hasMessageContaining("GEMINI_API_KEY");

        LlmRouter withKey = new LlmRouter(LlmClientFactory.unmetered("key", "", "gemini-key", "http://ollama:11434"),
                keys, repository, "anthropic", "", Clock.fixed(NOW, ZoneOffset.UTC));
        withKey.update(LlmProvider.GEMINI, "gemini-2.5-flash", null, "admin");
        assertThat(withKey.current().provider()).isEqualTo(LlmProvider.GEMINI);
        assertThatThrownBy(() -> withKey.validate(LlmProvider.GEMINI, "gemini-2.5-pro", "https://proxy.example.com"))
                .hasMessageContaining("does not take a custom base URL");
    }

    @Test
    void connectionTestReportsFailureInsteadOfThrowing() {
        when(repository.load()).thenReturn(Optional.empty());
        LlmRouter router = router("key", "");

        // Nothing listens on port 9 (discard) of localhost: connection refused, reported as a result.
        LlmRouter.TestResult result = router.test(LlmProvider.OLLAMA, "llama3.1", "http://127.0.0.1:9");

        assertThat(result.ok()).isFalse();
        assertThat(result.error()).isNotBlank();
        assertThat(router.current().provider()).isEqualTo(LlmProvider.ANTHROPIC);
    }

    @Test
    void aKeyEnteredWithTheChangeEnablesAProviderWithNoServerKey() {
        when(repository.load()).thenReturn(Optional.empty());
        LlmRouter router = router("key", "");
        assertThat(router.keySource(LlmProvider.OPENAI)).isEqualTo(LlmRouter.KeySource.NONE);

        router.update(LlmProvider.OPENAI, "gpt-4o", null, "  sk-user-own-key-1234 ", "admin");

        assertThat(router.current().provider()).isEqualTo(LlmProvider.OPENAI);
        assertThat(router.keySource(LlmProvider.OPENAI)).isEqualTo(LlmRouter.KeySource.CONSOLE);
        assertThat(router.resolveKey(LlmProvider.OPENAI)).isEqualTo("sk-user-own-key-1234");
        assertThat(keys.info(LlmProvider.OPENAI)).hasValueSatisfying(info -> {
            assertThat(info.hint()).isEqualTo("…1234");
            assertThat(info.updatedBy()).isEqualTo("admin");
        });
        verify(repository).save(any(LlmSettings.class), any(LlmSettings.class), eq(true));
    }

    @Test
    void consoleKeyWinsOverEnvKeyAndRemovingItFallsBack() {
        when(repository.load()).thenReturn(Optional.empty());
        LlmRouter router = router("env-anthropic-key", "");
        assertThat(router.keySource(LlmProvider.ANTHROPIC)).isEqualTo(LlmRouter.KeySource.ENVIRONMENT);

        router.update(LlmProvider.ANTHROPIC, "claude-sonnet-5-5", null, "sk-ant-mine-9876", "admin");
        assertThat(router.resolveKey(LlmProvider.ANTHROPIC)).isEqualTo("sk-ant-mine-9876");

        var before = router.chatClient();
        router.removeKey(LlmProvider.ANTHROPIC, "admin");
        assertThat(router.keySource(LlmProvider.ANTHROPIC)).isEqualTo(LlmRouter.KeySource.ENVIRONMENT);
        assertThat(router.resolveKey(LlmProvider.ANTHROPIC)).isEqualTo("env-anthropic-key");
        assertThat(router.chatClient()).isNotSameAs(before);
    }

    @Test
    void cannotRemoveTheOnlyKeyOfTheActiveProvider() {
        when(repository.load()).thenReturn(Optional.empty());
        LlmRouter router = router("key", "");
        router.update(LlmProvider.OPENAI, "gpt-4o", null, "sk-only-key-abcd", "admin");

        assertThatThrownBy(() -> router.removeKey(LlmProvider.OPENAI, "admin"))
                .isInstanceOf(InvalidLlmSettingsException.class)
                .hasMessageContaining("Switch to another provider first");
        assertThat(router.keySource(LlmProvider.OPENAI)).isEqualTo(LlmRouter.KeySource.CONSOLE);

        router.update(LlmProvider.ANTHROPIC, "claude-sonnet-5-5", null, "admin");
        router.removeKey(LlmProvider.OPENAI, "admin");
        assertThat(router.keySource(LlmProvider.OPENAI)).isEqualTo(LlmRouter.KeySource.NONE);
        assertThatThrownBy(() -> router.removeKey(LlmProvider.OPENAI, "admin"))
                .hasMessageContaining("No API key");
    }

    @Test
    void malformedKeysAreRejectedAndNothingChanges() {
        when(repository.load()).thenReturn(Optional.empty());
        LlmRouter router = router("key", "");

        assertThatThrownBy(() -> router.update(LlmProvider.OPENAI, "gpt-4o", null, "sk with spaces", "admin"))
                .isInstanceOf(InvalidLlmSettingsException.class);
        assertThatThrownBy(() -> router.update(LlmProvider.OPENAI, "gpt-4o", null, "short", "admin"))
                .isInstanceOf(InvalidLlmSettingsException.class);
        assertThat(router.current().provider()).isEqualTo(LlmProvider.ANTHROPIC);
        assertThat(router.keySource(LlmProvider.OPENAI)).isEqualTo(LlmRouter.KeySource.NONE);
        verify(repository, never()).save(any(), any(), anyBoolean());
    }

    @Test
    void connectionTestAcceptsACandidateKeyWithoutStoringIt() {
        when(repository.load()).thenReturn(Optional.empty());
        LlmRouter router = router("key", "");

        // Without a key the test is refused up front; with one it passes validation (no network here).
        assertThatThrownBy(() -> router.test(LlmProvider.OPENAI, "gpt-4o", null))
                .isInstanceOf(InvalidLlmSettingsException.class);
        assertThat(router.validate(LlmProvider.OPENAI, "gpt-4o", null, true).provider()).isEqualTo(LlmProvider.OPENAI);
        assertThatThrownBy(() -> router.test(LlmProvider.OPENAI, "gpt-4o", null, "bad key"))
                .isInstanceOf(InvalidLlmSettingsException.class);
        assertThat(router.keySource(LlmProvider.OPENAI)).isEqualTo(LlmRouter.KeySource.NONE);
    }

    @Test
    void aKeySentWithOllamaIsIgnored() {
        when(repository.load()).thenReturn(Optional.empty());
        LlmRouter router = router("key", "");
        router.update(LlmProvider.OLLAMA, "llama3.1", null, "whatever-key", "admin");
        assertThat(keys.info(LlmProvider.OLLAMA)).isEmpty();
        verify(repository).save(any(LlmSettings.class), any(LlmSettings.class), eq(false));
    }
}
