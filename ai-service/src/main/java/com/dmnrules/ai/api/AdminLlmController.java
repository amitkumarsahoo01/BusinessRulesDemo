package com.dmnrules.ai.api;

import com.dmnrules.ai.admin.AdminAuthorizer;
import com.dmnrules.ai.admin.AdminInterceptor;
import com.dmnrules.ai.llm.InvalidLlmSettingsException;
import com.dmnrules.ai.llm.LlmApiKeyStore;
import com.dmnrules.ai.llm.LlmClientFactory;
import com.dmnrules.ai.llm.LlmProvider;
import com.dmnrules.ai.llm.LlmRouter;
import com.dmnrules.ai.llm.LlmSettings;
import com.dmnrules.ai.llm.LlmSettingsRepository;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Admin console: view and change which LLM answers chat questions, and with which API key. Access
 * is enforced for the whole {@code /api/ai/admin/**} path by {@link AdminInterceptor}. A key can be
 * sent with a save or a connection test; it is write-only — responses say where each provider's key
 * comes from and show its last four characters, never the key.
 */
@RestController
@RequestMapping("/api/ai/admin/llm")
public class AdminLlmController {

    private final LlmRouter router;
    private final LlmSettingsRepository repository;

    public AdminLlmController(LlmRouter router, LlmSettingsRepository repository) {
        this.router = router;
        this.repository = repository;
    }

    /**
     * {@code apiKeySource}: "console" (entered by an admin), "environment" (server env var) or "none".
     * {@code apiKeyHint}/{@code apiKeyUpdatedBy}/{@code apiKeyUpdatedAt} describe a console key only.
     */
    public record ProviderOption(String id, String label, boolean apiKeyConfigured, boolean requiresApiKey,
            String apiKeySource, String apiKeyHint, String apiKeyUpdatedBy, Instant apiKeyUpdatedAt,
            boolean envKeyConfigured, String apiKeyEnvVar, boolean supportsBaseUrl, String defaultBaseUrl,
            String defaultModel, List<String> suggestedModels) {
    }

    public record CurrentSettings(String provider, String model, String baseUrl, String updatedBy, Instant updatedAt) {
    }

    /** {@code keysPersisted}: false when console keys live in memory only (no LLM_KEY_ENCRYPTION_SECRET). */
    public record LlmAdminView(CurrentSettings current, List<ProviderOption> providers, boolean keysPersisted,
            List<LlmSettingsRepository.HistoryEntry> history) {
    }

    /** {@code apiKey} is optional: blank keeps the provider's current key. */
    public record LlmSettingsRequest(String provider, String model, String baseUrl, String apiKey) {
    }

    @GetMapping
    public LlmAdminView get() {
        return view();
    }

    @PutMapping
    public LlmAdminView update(@RequestBody LlmSettingsRequest request,
            @RequestAttribute(AdminInterceptor.ADMIN_ATTRIBUTE) AdminAuthorizer.VerifiedUser admin) {
        router.update(provider(request.provider()), request.model(), request.baseUrl(), request.apiKey(),
                admin.username());
        return view();
    }

    @PostMapping("/test")
    public LlmRouter.TestResult test(@RequestBody LlmSettingsRequest request) {
        return router.test(provider(request.provider()), request.model(), request.baseUrl(), request.apiKey());
    }

    /** Forgets the key entered in the console for a provider; its env var (if any) applies again. */
    @DeleteMapping("/keys/{provider}")
    public LlmAdminView removeKey(@PathVariable String provider,
            @RequestAttribute(AdminInterceptor.ADMIN_ATTRIBUTE) AdminAuthorizer.VerifiedUser admin) {
        router.removeKey(provider(provider), admin.username());
        return view();
    }

    private static LlmProvider provider(String id) {
        return LlmProvider.fromId(id).orElseThrow(() -> new InvalidLlmSettingsException("Unknown provider: " + id));
    }

    private LlmAdminView view() {
        LlmSettings s = router.current();
        LlmClientFactory factory = router.factory();
        List<ProviderOption> providers = Arrays.stream(LlmProvider.values())
                .map(p -> {
                    Optional<LlmApiKeyStore.KeyInfo> stored = router.keys().info(p);
                    return new ProviderOption(p.id(), p.label(), router.isKeyAvailable(p), p.requiresApiKey(),
                            router.keySource(p).name().toLowerCase(Locale.ROOT),
                            stored.map(LlmApiKeyStore.KeyInfo::hint).orElse(null),
                            stored.map(LlmApiKeyStore.KeyInfo::updatedBy).orElse(null),
                            stored.map(LlmApiKeyStore.KeyInfo::updatedAt).orElse(null),
                            p.requiresApiKey() && factory.hasEnvKey(p), LlmClientFactory.apiKeyEnvVar(p),
                            p.supportsBaseUrl(), factory.defaultBaseUrl(p), p.defaultModel(), p.suggestedModels());
                })
                .toList();
        return new LlmAdminView(
                new CurrentSettings(s.provider().id(), s.model(), s.baseUrl(), s.updatedBy(), s.updatedAt()),
                providers, router.keys().persistent(), repository.history(20));
    }
}
