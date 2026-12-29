-- Provider API keys entered by an admin in the console (M14). Encrypted at rest with AES-256-GCM
-- under a key derived from LLM_KEY_ENCRYPTION_SECRET (an env var, never stored here); the
-- plaintext never leaves ai-service and is never returned by any API. key_hint is the last four
-- characters, shown in the console so an admin can tell which key is in use. A key saved here
-- takes precedence over the provider's env var (ANTHROPIC_API_KEY, ...), which stays the fallback.
CREATE TABLE ai_llm_api_key (
    provider    text PRIMARY KEY,
    ciphertext  bytea NOT NULL,         -- 12-byte IV || AES-GCM ciphertext and tag
    key_hint    text NOT NULL,
    updated_by  text NOT NULL,
    updated_at  timestamptz NOT NULL DEFAULT now()
);

-- Who set or removed which provider's key, and when. Never the key itself. Append-only.
CREATE TABLE ai_llm_api_key_audit (
    id          bigserial PRIMARY KEY,
    provider    text NOT NULL,
    action      text NOT NULL CHECK (action IN ('SET', 'REMOVED')),
    key_hint    text,
    changed_by  text NOT NULL,
    changed_at  timestamptz NOT NULL DEFAULT now()
);

-- Marks provider changes that came with a new key, for the console's change history.
ALTER TABLE ai_llm_settings_audit ADD COLUMN api_key_changed boolean NOT NULL DEFAULT false;
