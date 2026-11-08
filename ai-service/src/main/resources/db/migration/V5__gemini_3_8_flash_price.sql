-- gemini-2.5-flash is no longer available to new Gemini API keys (404 "no longer available to new
-- users"); gemini-3.8-flash is the new default. Its list price is $0.75 / $3.75 per 1M tokens as an
-- introductory rate through 2026-12-31, then $1.50 / $7.50 from 2027-01-01. The budget guard uses the
-- 2027 rate so it never under-counts; lower it in Admin -> LLM spend & budget if you prefer.
-- ON CONFLICT DO NOTHING keeps a price an admin already entered for this prefix.
INSERT INTO ai_llm_price (provider, model_prefix, input_per_mtok, output_per_mtok) VALUES
    ('gemini', 'gemini-3.8-flash', 1.50, 7.50)
ON CONFLICT (provider, model_prefix) DO NOTHING;
