# Task 01 Spike Results

Measured on 2026-11-23 against `main` at `54867e1`:
- Quarkus 3.40.1.2, OTel SDK 1.62.0;
- quarkus-langchain4j 1.15.1 on LangChain4j 1.19.3 (agentic 1.19.3-beta29);
- quarkus-flow 1.3.0 (serverlessworkflow-impl-core 7.35.4.Final);
- quarkus-langfuse 0.9.1.

**How:** two throwaway `@QuarkusTest`s under `src/test/java/org/parasol/spike/`, both extending `IntakeFlowTestBase`:
- `SpikeAgentCaptureTests` ran in the bare `%test` group: a new complete claim, a not-a-claim email from a stranger, a
  resolver email (`UNSURE`) and a status question on seeded claim 1.
- `SpikeLangfuseTests` ran under `LangfuseExportTestProfile`: a new claim, then a `READY` decision.

Spike beans recorded what they saw: an `AgentListener`, AI service event observers, a Flow `WorkflowExecutionListener`, a
`SpanProcessor` and an `AFTER_SUCCESS` `ClaimCompleted` observer. Everything ran under `-Pollama` with stub keys, as CI
does. One measurement needed a **temporary** `@AgentListenerSupplier` method on `ClaimsMailboxAgent` (Q2). It was reverted
with `git checkout`, and all spike code has been deleted. Nothing was committed.

## Summary

| # | Question | Answer |
|---|---|---|
| 1 | Do `langfuse.observation.input`/`output`/`metadata.*` survive ingestion? | **Yes**, all three come back, the session id is kept and `AI_ONLY` keeps the span |
| 2 | How does an `AgentListener` reach every agent, and which span is current? | **Only a root `@AgentListenerSupplier` reaches every agent.** `Span.current()` inside it is **not reliable** (it depends on `HashSet` order) |
| 2b | Is the AI service span current in the AI service events? | **Yes, every time.** Arguments are positional |
| 3 | What serializes? | Every agent input and output does. `InvocationParameters` fails, and `AgenticScope` is `{}` |
| 4 | Is `APPLY_READY` current in an `AFTER_SUCCESS` observer, and does it end after the send? | **Yes and yes** |
| 5 | Attribute length limit? | **None by default.** 20 004 characters reached Langfuse intact. The count limit is 128 |
| 6 | What does `ClaimService` return? | **A whole `String`** |

---

## 1. Langfuse observation attributes round-trip: confirmed

**Setup:**
- An `AFTER_SUCCESS` observer of `ClaimCompleted` set `langfuse.observation.input`, `.output` and
  `.metadata.spike_key` on `Span.current()`, which was the `applyReady` span (see Q4). This is also task 05's mechanism.
- A `SpanProcessor` set the same keys in `onStart` on the `task.execute file` span, with a 20 004-character output.
- The test read the session back as `LangfuseSessionScoringService` does: `ObservationFilter`, `sessionId`, fields
  `core,basic,io,metadata`.

**Result** (40 observations in the session, both stamped spans present):

```
id=fec9ee0a08202d5d name=task.execute applyReady type=CHAIN session=9db02fe9-… input=spike-turns-input
  output={"spike":"approved-claim"} metadata={spike_key=spike-value, scope.name=…, resourceAttributes.…}
id=e76b51870bb60aeb name=task.execute file type=CHAIN session=9db02fe9-… input=spike-file-input outputLen=20004
  metadata={spike_len=20004, …}
```

- **Input and output** come back as `String`. A JSON-looking output is returned as the raw string, not parsed.
- **Metadata comes back,** with the `langfuse.observation.metadata.` prefix stripped (`spike_key`). It sits next to
  Langfuse's own `scope.*`/`resourceAttributes.*` keys, so a reader should look up its own keys rather than iterate the map.
  `ConversationExchange`'s Javadoc caveat ("not seen returning metadata for generations") doesn't apply to these `CHAIN`
  spans.
- **The session id is kept,** and the type stays `CHAIN` (from `LangfuseFlowSpanTypingProcessor`).
- **Setting attributes late works:** the `applyReady` attributes were written during the step body, not at `onStart`. A
  span is writable until it ends.
- **Why `AI_ONLY` keeps them:** in `FilteringAISpanExporter.isAiSpan`, any `langfuse.observation.*` key counts (it was
  already `.type=chain`).
  - **Caveat:** the filter keeps an AI span's *ancestors only if they are in the same export batch*
    (`filterAiSpansWithAncestors` walks `spansById` built from the batch). This is no problem for spans that carry their
    own `langfuse.observation.*`. It does matter for anything that relies on being an ancestor.
- No internal API is needed.

## 2. Agentic `AgentListener`: registration, coverage and the current span

### Registration (source)

- **A CDI `AgentListener` bean only reaches atomic AI agents.**
  - `AgenticRecorder.QuarkusAgenticContextConsumer.accept` (quarkus-langchain4j-agentic 1.15.1, ~line 362) adds every
    `Instance<AgentListener>` bean to `agentBuilder`. That builder is only the atomic `@Agent` AI services, plus decision
    agents in `configureDecisionAgent`.
  - Composites are built by quarkus-flow's `Flow{Sequential,Parallel,Conditional,Loop}AgentService`, which add only
    `FlowAgentContextListener.INSTANCE`.
- **quarkus-flow registers a CDI `AgentListener` of its own,** `FlowAgentInvocationNotifier`. A plain
  `CDI.current().select(AgentListener.class)` is ambiguous (measured: `AmbiguousResolutionException`).
- **`@AgentListenerSupplier`** (a static method on the agent interface, `DeclarativeUtil.buildListener` /
  `AgenticServices`) sets a listener on any declarative agent, composites included. With `inheritedBySubagents() == true`
  it is passed down (`ComposedAgentListener.composeWithInherited`,
  `AbstractQuarkusAgent.registerInheritedParentListener`).

### Coverage (measured)

| Registration | Agents that fired `before`/`afterAgentInvocation` |
|---|---|
| `@ApplicationScoped` CDI `AgentListener` bean only | `email-classifier-agent`, `claim-summary-agent`, `claim-sentiment-agent`, `incident-details-agent`. **Not** `claims-mailbox-agent`, `email-router`, `claim-extraction-workflow` or `unmatched-email-agent` |
| `@AgentListenerSupplier` on `ClaimsMailboxAgent` (temporary), `inheritedBySubagents=true` | **Every agent:** the three composites, `unmatched-email-agent`, `claim-follow-up-agent` and the four atomic ones. Each leaf fired once, even though it also had the CDI registration: the same client proxy was deduplicated by the `HashSet` |

- **Boundary:** `ClaimsMailboxAgent` has to name the listener, and the intake may not import `ai.scoring`. The spike used
  `CDI.current().select(AgentListener.class, NamedLiteral.of("spike"))`: a string-keyed contract, like
  `gen_ai.conversation.id` on Flow instance metadata.
  - `@Named` doesn't remove `@Default`, so the bean was *also* attached to every leaf by `AgenticRecorder`.
  - A qualifier that does remove `@Default` (SmallRye's `@Identifier("…")`) would keep it on the root path only.
- **Not covered:** `ClaimExtractionWorkflow` and `ClaimResolver` called directly, outside the root.
  `ClaimSentimentReassessor` calls `ClaimSentimentAgent` directly, and it would get the CDI registration only, if any.

### Inputs and outputs (measured)

| Agent | `AgentRequest.inputs()` | `AgentResponse.output()` |
|---|---|---|
| `claims-mailbox-agent` (root sequence) | `sentDate`, `correspondence`, `matchedClaim`, `requestedItems`, … (named) | `ClassifiedOutcome` `{"emailType":…,"outcome":{…}}` |
| `email-classifier-agent` (LLM) | `correspondence` | `EmailType` `"NEW_CLAIM"` |
| `email-router` (conditional) | `emailType`, `matchedClaim` | `IntakeOutcome$NewClaim` / `$NotAClaim` / `$StatusReply` |
| `claim-extraction-workflow` (parallel) | `sentDate`, `correspondence`, `requestedItems`, `extractedSoFar` | `ClaimExtraction` `{"summary":…,"sentiment":…,"details":{…}}` |
| `claim-summary-agent`, `claim-sentiment-agent` | `correspondence` | `String` |
| `incident-details-agent` | `sentDate`, `correspondence`, `requestedItems`, `extractedSoFar` | `IncidentDetails` |
| `unmatched-email-agent` (deterministic) | `emailType` | `IntakeOutcome$NotAClaim` `{"type":"notAClaim"}` |
| `claim-follow-up-agent` (LLM + tool) | `correspondence` **only**: no `InvocationParameters` | `String` |

The inputs are keyed by argument name, which fits a dataset item's input directly. `AgentInstance` also gives `name()`,
`type()`, `outputKey()`, `leaf()` and `parent()`.

### Which span is current: not reliable

- **What `ComposedAgentListener` does:** it keeps its listeners in a `HashSet` (`ComposedAgentListener(List)`), so the
  call order against `FlowAgentContextListener` follows identity hash codes.
  - `FlowAgentContextListener` *activates* the agent's Flow task context in `before` and *closes* it in `after`.
  - Whichever runs first changes what the other sees.
- **Measured, across boots:**
  - Boot A: the leaves' `before` saw their own `task.execute <method>-<n>` span, and `after` saw the parent's span (or
    none, for the parallel agents).
  - Boot B: the reverse.
  - The root never sees its own `workflow.execute claims-mailbox-agent` span. It always sees the step's
    `task.execute runAgents`.
- **Consequence:** the listener **cannot** write onto `Span.current()`. The proposed design has to change (see *Design
  impact*).
- **Every agent already has a span of its own,** from Flow's generated workflows:
  - Leaves: `task.execute <method>-<n>` with `gen_ai.operation.name=invoke_agent` and `gen_ai.agent.name`. That includes
    `task.execute decideUnmatchedOutcome-2` → `unmatched-email-agent`.
  - Composites: `workflow.execute <name>`, typed by `FlowSpanTypingProcessor` on 1.3.0, and by Flow itself on 1.4.0 (see
    *Re-measured on quarkus-flow 1.4.0*).
  - A composite's task span in its parent (`task.execute routeEmail-1`) has no `gen_ai.agent.name`.
  - In Langfuse the leaf task spans show as `CHAIN`, because `LangfuseFlowSpanTypingProcessor` types every
    `task.execute`. Only the composites' `workflow.execute` spans are `AGENT`.
- **Thread:** the parallel agents run on an unnamed (virtual) thread, the rest on Flow executor threads. `before` and
  `after` always ran on the same thread for a given agent.

### The rejected alternative: Flow's `WorkflowExecutionListener`

- **What it carries:** for the generated agentic workflows, `TaskStartedEvent`/`TaskCompletedEvent`/workflow events carry
  the **`AgenticScope` itself** as input and output. It serializes as `{}`, and the parallel leaves' task output is `null`.
- **The span isn't current either:** at priority 2000 the current span in the listener is the parent's, not the task's.
- So it doesn't give an agent's inputs or outputs.

## 2b. AI service events: deterministic

- **Observed:** plain CDI observers `@Observes AiServiceStartedEvent`, `AiServiceRequestIssuedEvent` and
  `AiServiceCompletedEvent` (`dev.langchain4j.observability.api.event`). No qualifier is needed:
  `AiServiceListenerAdapter.onEvent` fires them with an `@AiServiceSelector(aiServiceClass)` qualifier, which an
  unqualified observer receives.
- **Current span:** the `langchain4j.aiservices.<Simple>.<method>` span, in all of `STARTED`, `REQUEST_ISSUED` and
  `COMPLETED`. Measured for the five intake AI agents and `ClaimResolver`, every time. The events fire inside
  `SpanWrapper.wrap` (`AiServiceMethodImplementationSupport.doImplement0`).
- **What the events hold:**
  - `methodArguments()` is **positional** (no names). For `ClaimFollowUpAgent.answerClaimEmail` it **includes the
    `InvocationParameters`**.
  - `managedParameters()` is `{AgenticScope, AgentModelResponse}` for agents and **`null`** for `ClaimResolver`.
  - `result()` is the typed return value (e.g. `ClaimResolution` `{"kind":"UNSURE"}`).
  - `AiServiceRequestIssuedEvent.request().messages()` is the **rendered** system and user messages, so the "rendered
    prompt in item metadata" decision is reachable here, keyed by `invocationId()`.
- **A throwing observer doesn't break the call.** `DefaultAiServiceListenerRegistrar.fireEvent` catches it and logs a
  WARN (the spike's first NPE on a `null` `managedParameters()` was logged that way, and the run went on).
- **`ClaimService` was not run** (it needs an active chat scope over the websocket). It goes through the same
  `AiServiceMethodImplementationSupport` path, so the same holds by source.

## 3. Serialization through the Quarkus `ObjectMapper`

| Value | Result |
|---|---|
| Every agent input and output listed in Q2 (`String`, `EmailType`, `MatchedClaim`, `IncidentDetails`, `ClaimExtraction`, every `IntakeOutcome`, `ClassifiedOutcome`, `Set<MissingItem>`) | Serializes |
| `ClaimResolver`'s arguments (`String`, `List<PendingClaim>`) and its `ClaimResolution` result | Serializes |
| `InvocationParameters` (AI service events only; the agentic layer keeps it out of agent inputs) | **Fails:** `InvalidDefinitionException: No serializer found … FAIL_ON_EMPTY_BEANS`. Must be skipped, and must never be recorded anyway |
| `AgenticScope` (`DefaultAgenticScope`, Flow events) | Serializes as `{}`: useless. Skip it |
| `managedParameters()` | `null` for a non-agent AI service, so guard against it |
| `MatchedClaim.none()`, an all-`null` `IncidentDetails` | `{}`: the global `non-empty` inclusion drops nulls. A replayed item input loses explicit nulls (deserializing it gives the same `none()`) |
| `ClaimCategory` | Its label (`"Single vehicle"`), through `@JsonValue` |

## 4. The `APPLY_READY` span in an `AFTER_SUCCESS` observer: confirmed

```
CLAIM-COMPLETED-AFTER-SUCCESS span={task.execute applyReady … span=fec9ee0a08202d5d} recording=true
smtp send  template=claimInProcess parent=fec9ee0a08202d5d … (ends 3.5 ms before applyReady ends)
task.execute applyReady   (end = 0)
task.execute markInProcess (the tryCatch around it) ends 3 ms after applyReady
```

- **The current span:** the observer of `ClaimCompleted` (`TransactionPhase.AFTER_SUCCESS`, during
  `ReviewDecisionSteps.applyReady`) runs with the `applyReady` `task.execute` span current and recording. Attributes set
  there reached Langfuse (Q1).
- **The send:** `sendAfterCommit`'s `claimInProcess` send is a **child** of `applyReady` and ends before it. So a
  processor that fires when the `applyReady` span ends sees the final reply already sent, as the proposed end signal needs.
- **The trace:** the woken review run's `applyReady` is in the **first** run's trace when the same run waited and woke. A
  reclaimed or replacement run is a different trace, but the conversation id is the same.

## 5. Attribute value length

- **Quarkus:** `quarkus.otel.span.attribute.value.length.limit` is optional, with **no default**
  (`quarkus-opentelemetry` 3.40.1.2 config model), so it's unlimited. `quarkus.otel.span.attribute.count.limit` defaults
  to **128**.
- **Measured:** a 20 004-character `langfuse.observation.output` was intact in `SpanData` (`TestSpans`) and came back from
  Langfuse with the full 20 004 characters.
- **Not measured:** LGTM/Tempo. The test profiles disable LGTM, and the app doesn't set a Tempo limit. Treat it as
  unverified. Tempo can limit attribute sizes on ingest, so a cap of its own in task 04/05 is still the safe choice.
- **Count:** the intake task spans carry about 15 attributes. The few turn attributes added are far from 128.

## 6. What `ClaimService` returns

`String chat(ClaimBotQuery query)` (`org.parasol.chat.ai.ClaimService`). The streaming `Multi<String>` variant is
commented out. A chat dataset item would hold the whole answer.

## Other findings

- **quarkus-langfuse 0.9.1's Dev Service hardcodes port 3000.** `LangfuseDevServicesProcessor` opens a `Socket` to
  `localhost:3000` (`sipush 3000` in the bytecode) and skips the Dev Service if anything listens there, whatever
  `quarkus.langfuse.devservices.langfuse.port` says.
  - Every `@QuarkusTest` that needs Langfuse (all but `UiTestProfile`) then fails at boot with
    `quarkus.langfuse.base-url is required`.
  - It happened during this spike: another project's `otel_lgtm` container held 3000.
  - Worth an upstream issue (the user's own extension) and a CLAUDE.md note.
- **System properties on the `./mvnw` command line don't reach surefire's forked JVM** for this kind of Dev Service
  setting. Environment variables do.

## Design impact (proposed changes for the user)

> Measured on 1.3.0. Item 1's options are superseded by *Re-measured on quarkus-flow 1.4.0* → *Task 04 options, restated*.

1. **Task 04, agent capture: change the mechanism.**
   - The listener must be registered as a **root `@AgentListenerSupplier` on `ClaimsMailboxAgent`**, which returns a CDI
     bean selected by a string contract (e.g. `@Identifier("ai.scoring.agent-capture")`). It must say
     `inheritedBySubagents() == true`. This is the only hook that sees every agent with named inputs and typed outputs.
   - It **can't write onto `Span.current()`** (the order depends on the `HashSet`). Options:
     - **(a) Recommended:** the listener records the inputs and output, and writes them onto the agent's *own* span,
       found by a small `SpanProcessor` registry of open spans keyed by (trace id, `gen_ai.agent.name`). Leaves use
       `task.execute <method>-<n>`; composites use `workflow.execute <name>`, which `FlowSpanTypingProcessor` already
       types. Writing happens in `afterAgentInvocation`, while the span is still open.
       - **Still to verify in task 04:** whether a span can be found in `before` *and* `after` for the parallel agents,
         where one of the two callbacks has no context.
       - **The root has no `gen_ai.agent.name` span in its own trace position.** Its `workflow.execute
         claims-mailbox-agent` is typed by the processor, so it is still findable.
     - **(b)** The listener starts a span of its own. Its parent is order-dependent, so it's rejected.
     - **(c)** File an upstream issue asking LangChain4j for a deterministic order (a `LinkedHashSet`) in
       `ComposedAgentListener`, next to langchain4j/langchain4j#6913, and live with (a) until it's released.
2. **Task 04, AI services that aren't agents:** the AI service events are reliable (the span is current). They must skip
   `InvocationParameters` and `LangChain4jManaged` arguments, and guard against a `null` `managedParameters()`. Their
   arguments are positional; names would come from the method's parameters (`@V` / parameter names), and that is task 02's
   call. `REQUEST_ISSUED` gives the rendered prompt for an LLM-backed agent's item metadata, correlated by
   `invocationId()`, or by the AI service span being a child of the agent's task span.
3. **Task 05 is confirmed as proposed.** Set the end and turn attributes on `Span.current()` in an `AFTER_SUCCESS`
   observer (or in the step) inside `applyReady`. The span ends after the final reply has been sent.
4. **Task 06:** Langfuse returns the observation `input`/`output` as strings and metadata without the prefix, mixed with
   Langfuse's own keys. Consider typing leaf agent task spans `AGENT` rather than `CHAIN` once they carry agent data.
5. **Task 03 is unaffected.**

---

## Re-measured on quarkus-flow 1.4.0 (#311)

Re-measured on 2026-11-23 against #311's head (`gh286/flow-1.4.0` at `a0b6a75`: quarkus-flow 1.4.0, the rest as above), because
#311 changes Flow's agent span typing. Only Q2 depends on Flow's version, and Q1, Q2b and Q3–Q6 stand.

**How:** a throwaway `SpikeAgentCaptureTests` (bare `%test` group, `IntakeFlowTestBase`, `-Pollama` with stub keys) sent
a new complete claim, a not-a-claim email from a stranger and a status question on seeded claim 1. A temporary root
`@AgentListenerSupplier` on `ClaimsMailboxAgent` returned an `@Identifier("spike-agent-capture")` listener
(`inheritedBySubagents() == true`), and a `SpanProcessor` logged every `task.execute`/`workflow.execute` span at start and
end. It ran in **three separate boots**. Then the temporary method was reverted with `git checkout`, the spike code and the
scratch branch were deleted, and nothing was committed.

### What 1.4.0 changes (source)

- **`FlowSpanTypingProcessor` is gone.** Flow types a generated workflow's `workflow.execute` span itself, at start, as
  `invoke_agent` with `gen_ai.agent.name` from the composite annotation's `name`. Every intake agent's `name` is the
  kebab-case of its class, so `AgentRequest.agentName()` equals `gen_ai.agent.name`.
- **Leaf agents are typed at runtime.** `FlowAgentContextListener.beforeAgentInvocation` activates the agent's task context,
  then calls `FlowAgentInvocationListener.current().onAgentInvoked(name)`. `OTelAgentInvocationListener` then sets
  `gen_ai.operation.name`/`gen_ai.agent.name` on that `task.execute` span (`FlowTaskSpanRef`, first claim wins).
- **Flow keeps every subagent's task context in the agentic scope.** `FlowPlanner` stores a
  `FlowContextPropagator.Snapshot` under `"flow.agent.context:" + agentId` (`FlowAgentContextListener.contextKey`), and
  `FlowAgentContextListener` activates it. **Both are `io.quarkiverse.flow.internal`** (`FlowContextPropagator`), and the key
  prefix is package-private.
- **Not changed:** LangChain4j 1.19.3's `ComposedAgentListener` still keeps its listeners in a `HashSet`
  (langchain4j/langchain4j#6913), and `FlowAgentInvocationNotifier` is still a CDI `AgentListener`.

### Measured (three boots, identical)

| Agent | Snapshot in the scope? | `Span.current()` in `before` | `Span.current()` in `after` | Activating the snapshot gives | Still recording in `after`? |
|---|---|---|---|---|---|
| `claims-mailbox-agent` (root, 3 runs) | **No** | the step's `task.execute runAgents` | `task.execute runAgents` | – | – |
| Composites: `email-router`, `claim-extraction-workflow` (4) | Yes | the parent's span | its own task span | its task span in the parent workflow (`task.execute routeEmail-1`, `extractClaim-0`) | Yes |
| Sequential leaves: classifier, follow-up, unmatched (5) | Yes | the parent's span | its own `task.execute <method>-<n>` | its own `task.execute <method>-<n>` | Yes |
| Parallel leaves: summary, sentiment, details (3) | Yes | **none** (an unnamed virtual thread) | its own task span | its own task span | Yes |

- **Every boot ran our listener before Flow's,** in both callbacks. On 1.3.0 the spike saw both orders across boots, so
  three matching boots don't prove the order is fixed. It's still a `HashSet`. **`Span.current()` is still not usable on its
  own.**
- **Activating Flow's snapshot inside our listener made the agent's own task span current every time,** for each of the 15
  subagent invocations, in `before` and `after`, in all three boots, whatever ran first. The span was recording in `after`,
  so attributes written there land on it.
- **When the leaves are named:** a leaf's `task.execute` span has no `gen_ai.agent.name` at `onStart`. It has it by
  `onEnd`, and, seen through the snapshot, by `afterAgentInvocation`. The composites' `workflow.execute` spans are named at
  `onStart`. So a `SpanProcessor` registry keyed by `gen_ai.agent.name` at start can't find the leaves.
- **The composite's own span:** the snapshot gives the composite's *task* span in its parent workflow (`routeEmail-1`), not
  its `workflow.execute email-router` span, which is that task span's child.
- **The root:** no snapshot, since `AgentStep` calls it directly. The step's `task.execute runAgents` is current in both
  callbacks in every boot (as on 1.3.0). The root's own `workflow.execute claims-mailbox-agent` span exists and is typed at
  start.

### Task 04 options, restated

- **(a) A `SpanProcessor` registry of open spans,** keyed by (trace id, `gen_ai.agent.name`): it no longer depends on a
  deleted workaround, but it **can't find leaves at `onStart`** (they're named later). It would need to hold every
  `task.execute` span and read its name when the listener asks, and the parallel leaves' `before` has no context to give a
  trace id. More moving parts than either option below.
- **(d) Collect, then write once at the root:** the listener stores each agent's inputs and output against the root's
  `AgenticScope`, and writes them in the root's `afterAgentInvocation`, where `task.execute runAgents` is current in every
  boot. Public API only. **The cost:** the agents' I/O lands on one step span, not on each agent's own span.
- **(e) New: activate Flow's snapshot.** In `before`/`after`, the listener reads
  `agenticScope.executionContext("flow.agent.context:" + agentId)` and activates it, so the agent's own task span is
  current. Every subagent gets its I/O on its own span, and the parallel ones too. The root writes onto `runAgents` (or
  falls back to (d) for itself alone).
  - **The cost:** `io.quarkiverse.flow.internal.FlowContextPropagator` and a package-private key. That needs an upstream
    issue and a documented workaround, like `FlowSpanTypingProcessor` was for quarkiverse/quarkus-flow#1122.
  - **Draft upstream issue (quarkus-flow):** *"Expose the task context of an agent invoked from a Flow workflow to other
    `AgentListener`s."* Today `FlowAgentContextListener` activates the snapshot, but a second listener's position in
    LangChain4j's `ComposedAgentListener` (a `HashSet`) decides whether it sees that context. Ask for a public accessor (for
    example `FlowAgentContext.activate(AgentRequest)` returning an `AutoCloseable`), or for the agent's span to be passed to
    `FlowAgentInvocationListener` as a public SPI with the request and response.
- **(c) Upstream, LangChain4j:** *"`ComposedAgentListener` should call its listeners in registration order"* (a
  `LinkedHashSet` in `ComposedAgentListener(List)`). Next to langchain4j/langchain4j#6913. Worth filing whichever option is
  chosen.

**Recommendation:** (e) for the subagents and (d) for the root, plus both upstream issues. (e) is the only option measured
to put each agent's I/O on its own span in every boot. Its one cost is an internal API, held to one class with a documented
removal condition. If an internal API is not acceptable, use (d).
