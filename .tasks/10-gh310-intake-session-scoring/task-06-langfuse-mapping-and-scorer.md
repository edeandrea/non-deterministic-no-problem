# Task 06: Langfuse Mapping, the Correspondence Judge and the Datasets

**Type:** Feature

## Goal

When an intake conversation ends, Langfuse gets three things:
- **one session score**, judged over the email thread;
- **one dataset item per agent invocation**, under task 02's names;
- **one conversation item** of the agreed shape.

A chat session is scored and recorded exactly as before, unless task 02 moved its dataset names. In that case drift
detection reads the new names.

## What to Do

1. **Design first.** Present every changed file, the judge's prompt included, in full, and wait for approval.
2. **Mapping processor** in `ai.scoring.langfuse.otel`, next to `LangfuseFlowSpanTypingProcessor`. It maps the neutral
   attributes from tasks 04 and 05 to `langfuse.observation.input`, `output` and `metadata.*`, as task 01 found them
   returned.
3. **`LangfuseSessionScoringService`:**
   - **Split** the session's observations into turns, agent invocations, AI services that aren't agents (Key Decision
     8), and generations.
   - **Score** (first read `PLAN.md` → *To revisit*: a Langfuse-native evaluator on the tagged end observation is an
     alternative to, or a complement of, the custom judge): a session that has turns goes to a new `CorrespondenceJudge` AI service. A session without turns keeps
     today's `SessionSentimentService` path.
   - **Datasets:**
     - per-agent items from the agent observations, not the generations, so a guardrail reprompt doesn't duplicate an
       item;
     - per-AI-service items (the chat's `ClaimService` included) from the AI service span's recorded arguments and
       result, not the generation's, so an item replays as the service call (Key Decision 8);
     - for an LLM-backed agent or AI service, its generations' inputs go in `metadata.prompt`;
     - the conversation item, from the turns and the end span, in the dataset the end span names.
4. **`CorrespondenceJudge`:**
   - `@RegisterAiService(modelName = "session-sentiment")`, with `@OutputGuardrails` like `SessionSentimentGuardrail`.
   - It reads the ordered, role-tagged transcript and returns a `SessionSentiment`, so the score config that
     `LangfuseEvaluationInitializer` creates and the dashboards still apply.
   - The prompt is written for an asynchronous email exchange between a customer and an organization. It stays generic,
     with no Parasol specifics, since `ai.scoring` is meant to be extractable.
5. **Drift detection:** `DriftDetectionOutputGuardrail` and `LangfuseDatasetSampleLoader` read names through task 02's
   naming type. If task 02 migrates the chat's datasets, write the migration as decided there.
6. **Items:**
   - Every item's metadata carries the session id, as today (`LangfuseSessionScoringServiceTests` checks it).
   - The conversation item's metadata adds the agents' pre-review values and the overridden flag.

## Files/Areas

- `src/main/java/ai/scoring/langfuse/otel/` (new mapping processor)
- `src/main/java/ai/scoring/langfuse/session/` (`LangfuseSessionScoringService`, `ConversationExchange`, the new judge and
  its guardrail, new item types)
- `src/main/java/ai/scoring/drift/DriftDetectionOutputGuardrail.java`,
  `src/main/java/ai/scoring/langfuse/evaluation/LangfuseDatasetSampleLoader.java` (names only)
- `src/main/resources/application.yml` (only if the judge needs config)
- Tests:
  - `IntakeLangfuseDeliveryTests`, extended on `LangfuseExportTestProfile` with `session-sentiment` stubbed on WireMock:
    take a claim to `In Process`, then assert one session score, a dataset per agent with input-argument items (and
    `metadata.prompt` for the LLM-backed ones), and one conversation item of the agreed shape;
  - `LangfuseSessionScoringServiceTests` (the chat), still passing;
  - a plain test for the judge's prompt rendering.
- Docs: `langfuse-evaluation.md` (tier 2), CLAUDE.md → *AI quality layer*.

## Key Points

- **No new `@TestProfile`;** the delivery tests already share `LangfuseExportTestProfile`.
- **The scoring stays best effort:** a failure logs and scores nothing, as today. It never escapes the async observer.
- **Polling:** `awaitSessionObservations` waits for "at least one complete exchange". For an intake session, that should
  mean the turns, or the score may run before the final turn is ingested. Check against the end span.
- **The judge's model under CI:** `session-sentiment` is stubbed in `LangfuseExportTestProfile`. Nothing new may need a
  real key.
- **Tier 3 (`%drift`) turns session scoring off** (`langfuse-ocp`), so dataset recording under `%drift` doesn't change.

## Done When

- [ ] A claim taken to `In Process` gets exactly one session score in Langfuse, from the correspondence judge.
- [ ] One dataset per agent that ran, under task 02's names, with argument inputs (prompts in metadata for LLM-backed
  agents), and one conversation item with the agreed input, expected output and metadata.
- [ ] The chat's scoring and datasets behave as before, or as task 02 decided, with drift detection reading the same names.
- [ ] `IntakeLangfuseDeliveryTests`, `LangfuseSessionScoringServiceTests` and `*ArchTests` pass under `-Pollama` and
  `-Pollama-openai`.
- [ ] `langfuse-evaluation.md` and CLAUDE.md are updated.
