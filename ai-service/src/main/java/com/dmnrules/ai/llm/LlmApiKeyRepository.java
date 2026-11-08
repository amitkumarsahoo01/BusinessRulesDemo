package com.dmnrules.ai.llm;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/** Encrypted provider keys ({@code ai_llm_api_key}) and their append-only audit trail. */
@Repository
public class LlmApiKeyRepository {

    private final JdbcTemplate jdbcTemplate;

    public LlmApiKeyRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    record Row(String provider, byte[] ciphertext, String keyHint, String updatedBy, Instant updatedAt) {
    }

    List<Row> findAll() {
        return jdbcTemplate.query("SELECT * FROM ai_llm_api_key", (rs, n) -> new Row(rs.getString("provider"),
                rs.getBytes("ciphertext"), rs.getString("key_hint"), rs.getString("updated_by"),
                rs.getTimestamp("updated_at").toInstant()));
    }

    @Transactional
    void upsert(LlmProvider provider, byte[] ciphertext, String keyHint, String actor, Instant at) {
        jdbcTemplate.update(
                """
                INSERT INTO ai_llm_api_key (provider, ciphertext, key_hint, updated_by, updated_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (provider) DO UPDATE SET ciphertext = EXCLUDED.ciphertext, key_hint = EXCLUDED.key_hint,
                    updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at
                """,
                provider.id(), ciphertext, keyHint, actor, Timestamp.from(at));
        audit(provider, "SET", keyHint, actor, at);
    }

    @Transactional
    void delete(LlmProvider provider, String actor, Instant at) {
        jdbcTemplate.update("DELETE FROM ai_llm_api_key WHERE provider = ?", provider.id());
        audit(provider, "REMOVED", null, actor, at);
    }

    void auditOnly(LlmProvider provider, String action, String keyHint, String actor, Instant at) {
        audit(provider, action, keyHint, actor, at);
    }

    private void audit(LlmProvider provider, String action, String keyHint, String actor, Instant at) {
        jdbcTemplate.update(
                "INSERT INTO ai_llm_api_key_audit (provider, action, key_hint, changed_by, changed_at) VALUES (?, ?, ?, ?, ?)",
                provider.id(), action, keyHint, actor, Timestamp.from(at));
    }
}
