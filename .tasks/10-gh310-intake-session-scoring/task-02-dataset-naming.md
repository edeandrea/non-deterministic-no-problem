# Task 02: Investigate and Decide the Dataset Naming Convention

**Type:** Investigation + decision (no production code)

## Goal

Choose one dataset naming convention that fits everything the datasets will now hold. Today's
`langchain4j.aiservices.<SimpleInterface>.<method>` names only LangChain4j AI services, and the datasets will span:
- **LLM-backed agents** (`EmailClassifierAgent`, `ClaimSummaryAgent`, `ClaimSentimentAgent`, `IncidentDetailsAgent`,
  `ClaimFollowUpAgent`);
- **deterministic agents** (`UnmatchedEmailAgent`);
- **composite agents** (`ClaimsMailboxAgent`, `ClaimExtractionWorkflow`, `EmailRouter`);
- possibly **AI services that aren't agents** (`ClaimResolver`, the chat's `ClaimService`, `GenerateEmailService`, …);
- **conversations** (`claim-intake`).

Record the decision, approved by the user, in `PLAN.md`, and update tasks 04–06 to match.

## Background

See `PLAN.md` → *Today's dataset naming* and *Capture hooks available*, and task 01's results. The current name is a
silent invariant across `AiServiceDatasetSpanProcessor`, `ConversationExchange` and `DriftDetectionOutputGuardrail`, and
CLAUDE.md warns that a rename orphans the recorded datasets.

## What to Do

1. **Survey what names are available for each kind** (from task 01): span names, `gen_ai.operation.name` /
   `gen_ai.agent.name`, the `@Agent` name, `outputKey`, the interface and method, Flow's workflow namespace and name.
   Check the current OTel GenAI semantic conventions for agent, workflow and tool naming, and say which version.
2. **Lay out two or three schemes,** for example:
   - kind-prefixed namespaces (`agent/…`, `ai-service/…`, `conversation/…`);
   - a name derived from the semantic conventions (`<gen_ai.operation.name>/<name>`);
   - today's names kept for AI services, with new namespaces only for the new kinds.

   For each one, show the concrete name every agent and AI service in the app would get.
3. **Weigh each scheme against:**
   - **Stability:** what renames break it (interface, method, package, `@Agent` name)?
   - **Ambiguity:** an atomic agent is also an AI service. Which name wins, and do both ever get recorded?
   - **Whether a dataset can be found in the Langfuse UI** and pasted into trace search, which is today's rationale in
     `AiServiceAttributes.DATASET_NAME`.
   - **Whether drift detection can rebuild the name from what it has** (`InvocationContext` in an output guardrail).
   - **Whether an extracted `ai.scoring` can name things without knowing the app.**
4. **AI services that aren't agents keep datasets** (Key Decision 8: their inputs and output are recorded on their span
   regardless). Decide their name, and what the chat's existing `langchain4j.aiservices.ClaimService.chat` data becomes:
   its items hold the generation's prompt, not the `ClaimBotQuery`, so they can't be replayed as the service call. The `%drift` demo reads it on the OpenShift Langfuse, so the
   options are: keep the name, migrate the items (a one-off script over the Langfuse API), or re-record.
5. **Propose the single place the convention lives:** a small naming type in `ai.scoring` shared by every writer, by the
   scorer and by `DriftDetectionOutputGuardrail`, replacing the bare `AI_SERVICES_PREFIX` coupling. Plan an ArchUnit rule
   if one can keep it single-sourced.

## Key Points

- **This is a decision for the user.** Present the options with a recommendation and wait.
- **Renaming a dataset is the same hazard CLAUDE.md describes for renaming an AI service:** drift detection passes
  silently when the name doesn't match. Whatever is chosen must say how a mismatch becomes visible.
- No production code in this task.

## Done When

- [ ] The options and the recommendation are presented; the user's decision is recorded in `PLAN.md` → Key Decisions.
- [ ] Every agent and AI service in the app has its concrete dataset name written down, in a table in `PLAN.md`.
- [ ] The migration of the chat's existing datasets is decided.
- [ ] Tasks 04–06 are updated to the decision.
