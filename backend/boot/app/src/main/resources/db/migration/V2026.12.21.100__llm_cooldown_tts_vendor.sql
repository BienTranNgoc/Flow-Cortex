-- A self-hosted TTS model cools down like any other model, so its vendor tag 'tts' joins the allowed vendors.
-- Additive: every existing row keeps passing the wider CHECK. The constraint name is the one set by
-- V2026.12.19.101.
--
-- Rollback (revert the code too), in one transaction, valid once no row carries vendor 'tts'. Include the
-- history delete so a later roll-forward does not skip this version:
--   BEGIN;
--   DELETE FROM llm_model_cooldown WHERE vendor = 'tts';
--   ALTER TABLE llm_model_cooldown DROP CONSTRAINT llm_model_cooldown_vendor_check;
--   ALTER TABLE llm_model_cooldown
--       ADD CONSTRAINT llm_model_cooldown_vendor_check CHECK (vendor IN ('gemini', 'ark', 'ollama'));
--   DELETE FROM flyway_schema_history WHERE version = '2026.12.21.100';
--   COMMIT;
ALTER TABLE llm_model_cooldown DROP CONSTRAINT llm_model_cooldown_vendor_check;

ALTER TABLE llm_model_cooldown
    ADD CONSTRAINT llm_model_cooldown_vendor_check CHECK (vendor IN ('gemini', 'ark', 'ollama', 'tts'));
