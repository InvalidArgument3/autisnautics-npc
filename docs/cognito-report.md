# Cognito — AI Minecraft agents
Research report | December 18, 2026

Source: https://youtu.be/aOdLP3jzWuA?t=837
Identification: Cognito (probable, not independently verified).

## Observed functionality
- Multiple simultaneous player-like AI agents with individual names.
- Natural-language chat and agent-to-agent communication.
- Floating task status indicators: thinking, busy, idle, task complete.
- Task completion, failure and refusal reporting.
- Apparent location awareness and distinct conversational personalities.
- Autonomous construction, persistent memory and independent long-term goals remain unverified.

## Proposed architecture (not verified source code)
Player or agent input -> agent context (identity, world state, memory) -> LLM decision layer -> validated gameplay functions -> deterministic execution -> world feedback and chat/status reporting. Use conventional game code for pathfinding and actions rather than inference every tick.

## Ramshackle application
Retain deterministic commander weighting and vehicle AI. Add an optional language-model layer for interpreting tactical orders, communicating via radio, reporting outcomes, and selecting validated actions such as capture, attack, scout and retreat. Individual personalities and persistent memory could be added later.

## Implementation priorities
- P0: natural-language orders, structured function calls, task status and outcome reporting.
- P1: personalities, contextual world awareness, agent-to-agent communication.
- P2: persistent memory and autonomous strategic planning.
- P3: emergent relationships and acquisition of new skills.

## Related projects
- Mindcraft CE: https://github.com/mindcraft-ce/mindcraft-ce
- SecondBrain: https://modrinth.com/mod/secondbrain
- Mineflayer: https://github.com/PrismarineJS/mineflayer (lessons and limits: [mineflayer-reference.md](mineflayer-reference.md))
- Voyager: https://github.com/MineDojo/Voyager
- Generative Agents: https://arxiv.org/abs/2304.03442

## Open questions
Developer, source code, public distribution, supported models, local inference, memory persistence, predefined versus generated actions, inference cost, maximum agent count, autonomous goal formulation and construction capabilities.

## Limitations
This report consolidates the preceding conversation's sampled-video observations. It is not a full transcript or independent source-code audit. The project identification and technical architecture are not confirmed. The Ramshackle integration is a proposal, not an existing implementation.
