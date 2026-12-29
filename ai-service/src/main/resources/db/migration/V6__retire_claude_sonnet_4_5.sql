-- Anthropic retired claude-sonnet-4-5-20250929 on 2026-11-30; calls now return 404 "model not found".
-- The stored setting wins over the code default on start, so an install that saved it would stay
-- broken. Move it to claude-sonnet-5-5 and record the change in the (append-only) settings audit.
INSERT INTO ai_llm_settings_audit (provider, model, base_url, prev_provider, prev_model, changed_by)
SELECT provider, 'claude-sonnet-5-5', base_url, provider, model, 'migration:V6'
FROM ai_llm_settings
WHERE provider = 'anthropic' AND model LIKE 'claude-sonnet-4-5%';

UPDATE ai_llm_settings
SET model = 'claude-sonnet-5-5', updated_by = 'migration:V6', updated_at = now()
WHERE provider = 'anthropic' AND model LIKE 'claude-sonnet-4-5%';
