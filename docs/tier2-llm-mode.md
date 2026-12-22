# Tier 2 LLM Mode

Opt-in declarative LLM layer for `autisnautics-npc`, built on top of `invalid-dev` (`90e19aa`).

## Hard Constraints & Defaults

- **Default OFF:** `config/autisnautics_npc-llm.toml` defaults to `enabled = false` with no endpoint or model, and [changes apply live](multiplayer.md#server-setup). Zero LLM calls per tick at runtime.
- **Credentials:** API keys are read from `NPC_LLM_KEY` or `config/autisnautics_npc-llm.key` — never stored in TOML, never logged, never included in exception text.
- **No free-form code:** Tier 2 never generates Java or KubeJS. Outputs are strictly schema-constrained JSON.
- **Provider selection:** `LlmService` uses `AnthropicClient` for both kinds of endpoint. It speaks Chat Completions when the URL ends in `/chat/completions` and Messages otherwise, and hands one-shot orders on a chat endpoint to `OpenAiChatClient`.

## Architecture

### Path 1 — One-shot NL Command → Team Order JSON
- Class: `dev.autisnautics.npc.llm.OrderParser`
- Unifies the Experiment D undersea order parser (`tools/undersea_order.py`).
- Strict schema: `item` (namespaced id), `count` (`1..2304`), `zone` (non-blank string), `hint` (`auto | shaft | dive`), `airReserve` (`0..300`).
- Rejects duplicate keys, unknown keys, wrong types, non-JSON, oversized payloads, or out-of-range values.
- Zero tokens per tick after dispatch to Tier 0.

### Path 2 — Event-triggered Low-Confidence Failure → Bounded Proposal
- Classes: `dev.autisnautics.npc.skill.Tier2Proposal`, `dev.autisnautics.npc.skill.Tier2Router`
- Invoked once only when Tier 0 records a `LifeTrace` failure and Tier 1 (`Choice`/`Score`/`Noul`) returns `unknown` or confidence below threshold (`0.8`).
- Strict tagged union of **only 3 allowed outcomes**:
  1. `new_skill`: declarative Behavior-Tree JSON (`sequence` / `fallback` / `guard` / `abort_if`, `status = "candidate"`).
  2. `patch_skill`: bounded version bump patch (`targetId`, `fromVersion`, `skill.version == fromVersion + 1`, `status = "candidate"`).
  3. `primitive_gap`: structured report naming a missing low-level primitive/action hook (`primitive`, `reason`).
- `new_skill` and `patch_skill` must pass the existing `SkillRegistry.promote(...)` validation gate before promotion to `skills/verified.jsonl`.
- High-confidence Tier 1 matches return immediately with zero LLM calls.

## Budget & Safety Controls
- Reuses `LlmBudget` (daily token cap, global RPM, per-player RPM).
- Off-thread async execution via `HttpClient` (`npc-llm-openai` / `npc-llm` daemon threads).
- Response size cap (1 MB) and HTTP 401 automatic switch-off.

## Verification

### JUnit
- **Java 21:** 165 tests, 0 failures, 0 skipped (21 suites)
- **Java 25:** 165 tests, 0 failures, 0 skipped (21 suites)

### Live BC-250 Gateway Smoke Check (`http://192.168.1.37:8089/v1/chat/completions`)
| Model | Path | Latency | Tokens | Schema Valid |
|---|---|---|---|---|
| `qwen4-35b-a3b-iq2-fast` | Path 1 (NL Order) | 60026 ms | - | Timeout (60s cap) |
| `qwen4-35b-a3b-iq2-fast` | Path 2 (Proposal) | 43255 ms | 123 | True |
| `muse-glimmer-1.5-30b` | Path 1 (NL Order) | 11671 ms | 403 | True |
| `muse-glimmer-1.5-30b` | Path 2 (Proposal) | 11599 ms | 370 | True |
