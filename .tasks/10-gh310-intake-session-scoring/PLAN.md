# Issue #310: Session-Score the Email Intake's Conversations — Task Execution Plan

## Your Mission

When the email intake (#216) finishes a claim, give the claim's whole conversation a tier-2 session score, the way a chat
session gets one. Also record the agents' work and the conversation itself as Langfuse datasets that can be replayed later.

Today an intake conversation never ends, so it's never scored. Firing the "conversation ended" event alone wouldn't be
enough either: the session scorer would read agent prompts and their JSON as if they were a chat. This work has three parts:
- **Ending the conversation** at the right moment, without the intake referencing `ai.scoring`.
- **Putting the real email thread into Langfuse,** and judging that thread.
- **Recording a dataset per agent** (an agent isn't necessarily an AI service) **and one for the whole conversation.**

**GitHub issue:** [#310](https://github.com/edeandrea/non-deterministic-no-problem/issues/310)
**Plan File:** `.tasks/10-gh310-intake-session-scoring/PLAN.md`
**Tasks Directory:** `.tasks/10-gh310-intake-session-scoring/`

## Execution Steps

### 1. Read This Plan
Find the next incomplete task, and read the key decisions and notes left by earlier agents.

**Before starting any task, bring in whatever is new on `main`.** Run `git fetch origin` and merge `origin/main` into
the branch. Merge rather than rebase, since the branch is pushed. Then check whether anything that came in changes the
task or a decision recorded here, such as a dependency bump, a renamed class or a new convention in `CLAUDE.md`. If it
does, say so before starting the task.

### 2. Understand Your Task
Read your task file in `.tasks/10-gh310-intake-session-scoring/task-XX-*.md`: Goal, Key Points, Done When.

### 3. Execute the Task
- Follow `CLAUDE.md` and `CODE_STANDARDS.md`.
- Make sure it compiles under both CI profiles: `./mvnw -B clean test-compile -Pollama` and
  `./mvnw -B clean test-compile -Pollama-openai`.
- Run `./mvnw test -Dtest='*ArchTests'` after every code task.
- **Before touching a production class, present the design and every affected file in full, and wait for approval.**
  This is the user's standing preference: don't go straight from diagnosis to implementation.
- **Update every affected document in the same task.**
- Check every Done When item.

### 4. Update This Plan
Mark the task complete, add a 1–2 sentence outcome under Shared Context, and record decisions that affect later tasks.

### 5. Await Approval (MANDATORY)
Wait for the user's confirmation before moving on.

### 6. Review Task List (MANDATORY)
Re-assess the remaining tasks: split, merge, remove, reorder or add any?

### 7. Present Review Findings (MANDATORY)
Present findings even if nothing needs to change, and wait for approval.

### 8. Update Task Files (if approved)
Edit or create task files and update `## Task Plan`.

---

## Task Plan

- [x] [task-01-spike.md](task-01-spike.md): Spike: the Langfuse mapping, agent capture hooks, the end span, attribute limits
- [ ] [task-02-dataset-naming.md](task-02-dataset-naming.md): Investigate and decide the dataset naming convention
- [ ] [task-03-end-signal.md](task-03-end-signal.md): The conversation core's end signal (`ConversationEndSpanProcessor`)
- [ ] [task-04-agent-capture.md](task-04-agent-capture.md): Agent inputs and outputs on spans (agentic `AgentListener`, plus AI services that aren't agents)
- [ ] [task-05-intake-turns-and-end.md](task-05-intake-turns-and-end.md): The intake's turns and conversation end, as span attributes
- [ ] [task-06-langfuse-mapping-and-scorer.md](task-06-langfuse-mapping-and-scorer.md): Langfuse mapping, the correspondence judge and the datasets
- [ ] [task-07-docs-and-verification.md](task-07-docs-and-verification.md): Documentation, diagrams, full verification and the PR

> **Branch and PR: confirm before branching.** One branch off `main` (suggested `gh310-intake-session-scoring`) and one
> PR into `main`. Suggested title: *Session-score the email intake's conversations*. No closing keyword in the title; the
> body ends `Closes #310`.

---

## Shared Context

Established on 2026-11-23 against `main` at `47a867e` (Quarkus 3.40.1.2, quarkus-langchain4j 1.15.1 on LangChain4j
1.19.3, quarkus-flow 1.3.0, quarkus-langfuse 0.9.1). quarkus-flow 1.4.0 arrives with #311; task 01's Q2 was re-measured on it. Line numbers drift; re-read before relying on one.

### Why intake conversations aren't scored today (verified)

- **One caller fires the event.** `ConversationEvents.ended(...)` is called only by the chat's
  `ai.scoring.conversation.chat.ConversationalBaggageHandler` (on `ChatScopeEnded`). The only observer,
  `ai.scoring.evaluation.ConversationEndedScorer`, therefore only ever scores chat sessions.
- **The Flow adapter tracks runs, not conversations.** `ai.scoring.conversation.flow.FlowConversationListener` records
  instance id → conversation id on start and forgets it on completed, failed and canceled. It fires nothing. A claim's
  conversation id (`ClaimIntakeState.intakeConversationId`) spans many runs: the first email, replies, the review wait,
  recovered and reclaimed runs.
- **The conversation id is per claim, and outlives intake.** `ClaimMatcher.match` reuses it for every later email from the
  claimant, follow-ups after `In Process` included. A not-a-claim or unmatched email gets a fresh UUID.
- **Already documented as a gap:** `docs/design/email-claim-intake.md` ("Nothing in the intake ends a conversation yet,
  so intake LLM calls get tier-1 scores but claims get no session score"),
  `.tasks/05-gh216-agentic-email-intake/PLAN.md` (~line 649), CLAUDE.md ("The intake never ends a chat scope, so its runs
  aren't scored").
- **The scorer is chat-shaped.** `LangfuseSessionScoringService` turns every observation with input and output into a
  `ConversationExchange`. `SessionSentimentService` reads those as "Question / Answer" pairs, and its examples are chat
  Q&A. In an intake session those observations are agent prompts and JSON. `create-dataset-on-session-close` would also
  record them under AI service names.
- **The boundary.** `DomainBoundaryArchTests.ONLY_CHAT_USES_SCORINGS_PUBLISHED_API` forbids the intake from referencing
  anything in `ai.scoring`, and `ScoringBoundaryArchTests` forbids the reverse. Every signal crosses as a string-keyed
  contract, the way `gen_ai.conversation.id` crosses as Flow instance metadata (`ClaimIntakeFlow.newRun`).

### Where things happen in the intake (for tasks 05–06)

- **The claim goes `In Process` in `ReviewDecisionSteps.markInProcess`.** It runs as the `APPLY_READY` task inside
  `tryCatch(MARK_IN_PROCESS, …)` in `ClaimIntakeFlow`, and does two things:
  - `applyReady` (`REQUIRES_NEW`) reads the agreement (`ReviewedFields.changes`) **before** `applyTo` changes the claim,
    then publishes `ClaimStatusChanged`, `ReviewDecisionApplied` and `ClaimCompleted`. These are observed
    `AFTER_SUCCESS`.
  - `sendAfterCommit` then sends the `claimInProcess` template. A send failure only logs and records a `RECOVERED`
    failure; the claim stays `In Process`.
- **The reply steps:** `ReplySteps` (`reply`, `replyNoMatchingClaim`, `replyWhichClaim`, `replyPolicyInconsistent`) and
  the two decision steps. Every branch is `reply → file`.
- **Sending:** `IntakeReplySender` (blocking, on a virtual thread with the OTel context). `ReplyRecorder` records the sent
  text (`Mail.getText()` after the send) as an `OUTBOUND` `ClaimCorrespondence` row. `ReplySent` is published inside
  `deliver`'s `smtp send` span.
- **`IntakeSpanAttributes`** (`org.parasol.intake.observability`) is the intake's one class that writes span attributes
  from activities (today `claim.intake.reply.template`). The steps keep no tracing code.
- **`IntakeActivity` values reach meter tags and must be bounded.** Any new activity that carries text must never reach
  `IntakeMetrics`.

### Capture hooks available (for task 04)

- **LangChain4j agentic `AgentListener`** (`beforeAgentInvocation(AgentRequest)` with `inputs()`,
  `afterAgentInvocation(AgentResponse)` with `output()`). It sees every agent: LLM-backed, deterministic
  (`UnmatchedEmailAgent`) and composite (`ClaimsMailboxAgent`, `ClaimExtractionWorkflow`, `EmailRouter`).
  - **Risk:** `ComposedAgentListener` stops at the first listener that throws (langchain4j/langchain4j#6913). That's why
    `ClaimsMailboxAgent`'s `MonitoredAgent` is commented out, and Flow's own `FlowAgentContextListener` is in the same
    chain.
- **quarkus-langchain4j 1.15.1 AI service events** (`io.quarkiverse.langchain4j.observability.AiServiceEvents`: `STARTED`,
  `COMPLETED`, …, adapted by `AiServiceListenerAdapter`). Each LangChain4j `AiServiceEvent` carries an `InvocationContext`
  (`interfaceName()`, `methodName()`, `methodArguments()`). `AiServiceCompletedEvent.result()` is the return value. These
  events cover every `@RegisterAiService` but not composite or deterministic agents.
- **Composite agents' spans:** Flow `workflow.execute`, typed by Flow itself since quarkus-flow 1.4.0 (#286, task 09c;
  `FlowSpanTypingProcessor` is gone) as `gen_ai.operation.name=invoke_agent` with `gen_ai.agent.name` = the kebab-case
  workflow name, now set explicitly as the composite annotations' `name`. Flow 1.4.0 also types each leaf-agent task
  (`task.execute`) `invoke_agent`, named after the agent: every intake agent's `name` is the kebab-case of its class
  (`email-classifier-agent`, …), enforced by `IntakeArchTests`; Langfuse still shows those tasks as `CHAIN`.

### Today's dataset naming (for task 02)

- **One name, three places.** The name is the AI service span name verbatim, `langchain4j.aiservices.<Simple>.<method>`:
  `AiServiceDatasetSpanProcessor` writes it, `ConversationExchange` resolves it (five-step fallback) and
  `DriftDetectionOutputGuardrail.getAIServiceName` rebuilds it from `InvocationContext`. All three share
  `AiServiceAttributes.AI_SERVICES_PREFIX`.
- **A mismatch is silent.** Drift detection returns `success` on `SampleLoadException`, so a wrong name looks like a pass.
- **Drift detection never replays inputs.** It judges the live answer against every sample's expected output
  (`.evaluate(params -> request.responseFromLLM()...)`).
- **The `%drift` demo depends on the current name.** It reads the populated `langchain4j.aiservices.ClaimService.chat`
  dataset on the OpenShift Langfuse.

### Key Decisions (user, 2026-11-23)

1. **The conversation ends when the claim goes `In Process`** (the reviewer marks it ready). Follow-ups after that aren't
   re-scored; claims that never get there aren't scored.
2. **The score uses the email thread:** turns of customer email → our reply, plus the reviewer's decisions. It's judged by
   a prompt written for asynchronous correspondence, not the chat sentiment prompt.
3. **Datasets: one per agent, plus one for the whole conversation.**
   - **An agent is not necessarily an AI service.** It can be LLM-backed, deterministic code or a composite. Every kind
     gets a dataset.
   - **A per-agent item's input is the agent's inputs; its expected output is the agent's output.** Only an LLM-backed
     agent also carries its rendered prompt(s), in the item's metadata.
   - **Not settled:** whether AI services that aren't agents (`ClaimResolver`, and the chat's existing per-AI-service
     datasets) keep datasets, and under which name. Task 02 decides it.
4. **The conversation item, one per claim:**
   - **Input:** the ordered turns (customer emails and reviewer decisions; photos as references only).
   - **Expected output:** the reviewer-approved claim fields, plus per turn the email's classification, the matched-claim
     kind and the items we asked for. No reply text.
   - **Metadata:** the agents' values from **before** the review, plus the overridden flag (`ReviewedFields.changes`).
     A `READY` decision carries every field, so the reviewer's values *are* the approved claim.
5. **On replay, a decision is fed in as its outcome and asked items only**, so the reviewer's values can't make the test
   pass trivially. **Out of scope:** the replay harness itself, and re-scoring after `In Process`.
6. **The dataset naming convention may need to be more generic** than `langchain4j.aiservices.*`, since datasets now span
   AI services, agents of every kind and conversations. Task 02 investigates and decides it before any capture or scorer
   code.
7. **Task 04 uses option (e), as a documented workaround** (2026-11-23): the agent listener activates Flow's own task
   context for each subagent (`agenticScope.executionContext("flow.agent.context:" + agentId)`, an
   `io.quarkiverse.flow.internal.FlowContextPropagator.Snapshot`) and writes the agent's inputs and output onto the span
   that makes current. The root has no snapshot and writes onto the current `task.execute runAgents` span.
   - **It is only a workaround,** for the missing public hook requested in quarkiverse/quarkus-flow#1183. The class says
     so in its Javadoc, CLAUDE.md lists it next to the other upstream-gated workarounds, and #286 tracks its removal.
   - **Delete condition:** a released quarkus-flow with #1183's public accessor or SPI. Then switch to it, and delete the
     internal-API code.
   - **Fails safe:** if the key or the `Snapshot` type changes, the listener finds no snapshot. It must then write nothing
     onto a wrong span, log once at WARN and carry on, and a test must catch that it found no snapshot for a subagent.
8. **Every AI service records its own inputs and output on its `langchain4j.aiservices.*` span, unconditionally**
   (2026-11-24, [#310 comment](https://github.com/edeandrea/non-deterministic-no-problem/issues/310#issuecomment-7142941263)).
   - **Now its own issue, [#314](https://github.com/edeandrea/non-deterministic-no-problem/issues/314),** for every AI
     service in the app. #310 builds on it: do #314 first (or as task 04's prerequisite), and keep only the agent
     listener in task 04.
   - **This overrides the "only if task 02 keeps them" in task 04.** It covers the chat's `ClaimService` too, not only the
     intake.
   - **Why:** a spike replaying the recorded `ClaimService.chat` dataset with quarkiverse/quarkus-langchain4j#3227's
     baseline comparison had to regex the `ClaimBotQuery` back out of the generation's prompt, since items are built from
     the generation (system message + rendered user message + RAG excerpt in one string). That breaks on any template
     change.
   - **Where:** in `ai.scoring` for now. An observer of quarkus-langchain4j's AI service events (`STARTED` →
     `InvocationContext.methodArguments()`, `COMPLETED` → `result()`) writes onto the AI service span, which task 01
     found is current during the events. It may move upstream later.
   - **Downstream:** task 06 builds dataset items from the AI service span's input/output, not the generation's; the
     rendered prompt goes in the item's metadata. An AI service that's also an agent is recorded once, by the agent
     listener.

### To revisit (user, before task 03)

- **Could Langfuse judge the conversation itself, instead of (or as well as) a custom `CorrespondenceJudge`?** Checked on
  2026-11-24 against Langfuse 4.70.1:
  - **No session-level evaluators.** Evaluation rules only ever match *observations*. In the API spec a rule is "one
    filter condition used to decide whether a live-ingested observation should be evaluated", and `sessionId` exists only
    as a filter column. Langfuse's docs say judges can't target sessions because it can't tell when a session has ended.
    Trace-level judges are legacy (Cloud cutover 2026-11-16). So the tier-2 gap in `langfuse-evaluation.md` still stands.
  - **What does exist at session level:** scores (`sessionId` on create-score, which tier 2 uses today), and human
    annotation queues and comments (`SESSION` targets).
  - **Langfuse's documented workaround:** tag the session's final trace (e.g. `conversation_end`), limit an observation
    evaluator to that tag, and have the app write the full conversation history onto that observation.
  - **Why it matters here:** the end span from tasks 03/05 (`conversation.ended`, on the `APPLY_READY` span) is exactly
    that final observation. If task 05/06 also wrote the whole email thread onto it as `langfuse.observation.input` and
    tagged it, a Langfuse-native evaluator could judge the conversation with no `CorrespondenceJudge` code.
  - **Trade-offs to weigh:**
    - The score would sit on that observation, not the session.
    - The judge prompt would live in Langfuse (set up through `LangfuseEvaluationInitializer`), not in code.
    - It would run on Gemini like tier 1, so not under the Ollama CI profiles.
    - The custom judge keeps the session score, testable prompts and WireMock coverage.
    - Could also do both.
  - **For comparison:** Datadog (session-level evaluations) and LangSmith (multi-turn online evaluators, once per
    completed thread) support this natively.
  - **Sources:** https://langfuse.com/resources/engineering/evaluating-sessions-conversations,
    https://langfuse.com/docs/evaluation/evaluation-methods/llm-as-a-judge.md

### Proposed design (to be confirmed task by task)

- **End signal (task 03):** `ai.scoring.conversation.ConversationEndSpanProcessor` (OTel SDK and CDI only). When a span
  carrying `conversation.ended=true` ends, it calls `ConversationEvents.ended(id)`, reading the id from the span's
  `gen_ai.conversation.id`. Firing at the span's end means the final reply has gone out first.
- **Intake (task 05):**
  - **Turns:** a new `ConversationTurn` activity, published by each reply step after its send. `IntakeSpanAttributes`
    writes `conversation.turn.role`, `.input`, `.output` and `.outcome` onto the step's `task.execute` span.
  - **End:** a `ConversationCompleted` activity (or an extended `ClaimCompleted`), published in `applyReady` and observed
    `AFTER_SUCCESS`. It sets `conversation.ended`, `.outcome`, `.metadata` and `.dataset.name` on the `APPLY_READY` span.
  - **Reply text:** `IntakeReplySender`'s send methods return the sent text.
- **Agent capture (task 04):** an agentic `AgentListener` adapter in `ai.scoring` for every agent. It must never throw. The
  AI service event observer handles AI services that aren't agents, if task 02 keeps them.
- **Langfuse (task 06):**
  - **Mapping:** a processor in `ai.scoring.langfuse.otel` maps the neutral attributes to
    `langfuse.observation.input`/`output`/`metadata.*`. quarkus-langfuse 0.9.1's `AI_ONLY` filter keeps spans that carry
    `langfuse.observation.*`.
  - **Judging:** the scorer splits a session's observations by kind. A session with turns goes to a new
    `CorrespondenceJudge` (model `session-sentiment`, same `SessionSentiment` categories); a chat session keeps today's
    path.
  - **Datasets:** per-agent items come from agent observations, not generations. The conversation item is built from the
    turns and the end span.

### Task Outcomes

- **Task 01 (spike, 2026-11-23):** all six questions answered with evidence in [spike-results.md](spike-results.md).
  - **Confirmed:** Langfuse round-trips `langfuse.observation.input`/`output`/`metadata.*` on a `CHAIN` span, under
    `AI_ONLY`, with the session id. The `applyReady` span is current in an `AFTER_SUCCESS` observer and ends after the
    `claimInProcess` send. There is no attribute length limit, and 20 000 characters survive. The AI service events run
    with the AI service span current. `ClaimService` returns a `String`.
  - **Changes the task 04 design** (proposed, awaiting the user): only a root `@AgentListenerSupplier` on
    `ClaimsMailboxAgent`, inherited by subagents, reaches every agent. `Span.current()` inside it depends on
    `ComposedAgentListener`'s `HashSet` order, so the listener has to find the agent's own Flow span instead of
    writing onto the current one.
  - **Re-measured on quarkus-flow 1.4.0 (#311, 2026-11-23, three boots):** a leaf's `gen_ai.agent.name` is set at runtime,
    not at `onStart`, so a registry keyed by name at start can't find leaves. Flow keeps each subagent's task context in the
    agentic scope (`"flow.agent.context:" + agentId`, an `io.quarkiverse.flow.internal` `Snapshot`). Activating it inside
    our listener made the agent's own task span current for every subagent, in `before` and `after`, in all three boots.
    The root has no snapshot; `task.execute runAgents` is current for it every time. The options are restated in
    spike-results.md → *Re-measured on quarkus-flow 1.4.0*: (a) a registry, (d) collect and write at the root,
    (e) activate Flow's snapshot (internal API). **Awaiting the user's decision.**
  - **Upstream (2026-11-23):** langchain4j/langchain4j#7249 (issue) and #7250 (PR): `ComposedAgentListener` notifies in
    registration order, with the callbacks that close a scope in reverse. On its own it doesn't put an agent's I/O on its
    own span: our listener sees Flow's context in both callbacks only if it's registered after `FlowAgentContextListener`.
    Option (e)'s public replacement is requested in quarkiverse/quarkus-flow#1183 (a public accessor for the agent's task
    context, or a public SPI); (e)'s workaround would be deleted once a Flow release has it.

### Caveats & Problems

- **The working tree had unrelated uncommitted changes when this plan was written** (`CLAUDE.md`,
  `deploy-to-openshift.sh`, `langfuse-helm.values.yml`). Don't sweep them into this work.
- **CI has no real model keys, so every new test must pass under `-Pollama` and `-Pollama-openai`** with WireMock-stubbed
  models. `session-sentiment` is stubbed in `LangfuseExportTestProfile`.
- **No new `@TestProfile`:** each one is another full application boot.
- **quarkus-langfuse 0.9.1's Dev Service skips itself if anything listens on `localhost:3000`** (hardcoded; the
  configured port is ignored), and every Langfuse-backed test boot then fails with `quarkus.langfuse.base-url is
  required`. Free port 3000 (e.g. another project's LGTM) before running tests. Found in task 01.
