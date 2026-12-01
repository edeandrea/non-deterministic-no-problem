# Task 01: Spike: The Langfuse Mapping, Agent Capture Hooks, the End Span and Attribute Limits

**Type:** Spike (throwaway code; findings only)

## Goal

Answer, with evidence, the questions the design in `PLAN.md` rests on, and write the answers to
[spike-results.md](spike-results.md). No production code lands. Throwaway code lives on a scratch branch and is deleted.
Then stop for a decision with the user.

## What to Do

Answer each question with the class or method that proves it (from the dependency sources or a scratch test), and state
the version it was measured against.

### 1. Do Langfuse's observation attributes survive ingestion and come back from the API?

- **The test:** on a Flow `task.execute` span (already `langfuse.observation.type=chain`), set
  `langfuse.observation.input`, `langfuse.observation.output` and a `langfuse.observation.metadata.<key>`. Push it to the
  Langfuse Dev Service (`LangfuseExportTestProfile`) and read it back the way `LangfuseSessionScoringService` does
  (`ObservationFilter`, fields `core,basic,io,metadata`).
- **Questions:**
  - Are input, output and metadata returned?
  - Does quarkus-langfuse 0.9.1's `AI_ONLY` filter keep the span?
  - Does the span keep its session id?
- **Why it matters:** `ConversationExchange`'s Javadoc says the observations API "hasn't been seen returning metadata for
  generations", so metadata is the risky part. If metadata doesn't come back, say how the scorer can still recognize a
  turn, for example from its name or its output shape.

### 2. How does an agentic `AgentListener` get registered, and which span is current inside it?

- **Registration:** how to register a listener for *every* agent in quarkus-langchain4j 1.15.1 with quarkus-flow 1.3.0,
  next to Flow's `FlowAgentContextListener`. Options include a CDI bean, `@AgentListenerSupplier` and an attribute on
  `@SequenceAgent`.
- **Ordering:** whether the listener's place in `ComposedAgentListener` is deterministic. The chain stops at the first
  listener that throws (langchain4j/langchain4j#6913).
- **Inputs and outputs:** what `AgentRequest.inputs()` and `AgentResponse.output()` hold for each of three agents:
  - an LLM-backed agent (`EmailClassifierAgent`);
  - the deterministic `UnmatchedEmailAgent`;
  - a composite (`ClaimExtractionWorkflow`, `ClaimsMailboxAgent`).
- **Spans:** in `before`/`afterAgentInvocation`, which span is current (the AI service span, Flow's `workflow.execute`,
  something else) and which trace it's in. Does `UnmatchedEmailAgent` get a span of its own at all?

### 2b. Do the AI service events fire with the AI service span current?

- **What to observe:** `AiServiceEvents.STARTED`/`COMPLETED` (and what an observer of them looks like: a CDI observer or
  a listener bean) on `ClaimResolver` and on the chat's `ClaimService`.
- **Questions:** is the `langchain4j.aiservices.*` span current in the observer, and what do
  `methodArguments()` and `result()` hold?

### 3. What serializes, and what must be skipped?

- Serialize each agent's inputs and output, and each AI service's arguments and result, through the Quarkus
  `ObjectMapper`. List what fails or mustn't be recorded: `InvocationParameters` (the `ClaimStatusTools` scoping), other
  `LangChain4jManaged` values, the `AgenticScope`, `MatchedClaim.none()`.

### 4. Is the `APPLY_READY` span current in an `AFTER_SUCCESS` observer?

- Observe `ClaimCompleted` `AFTER_SUCCESS` during `ReviewDecisionSteps.applyReady` and log `Span.current()`.
- Is it the `APPLY_READY` `task.execute` span?
- Does that span end only after `sendAfterCommit`?

### 5. How long may an attribute value be?

- The OTel SDK's attribute value length limit as Quarkus configures it (`quarkus.otel.span.attribute.value.length.limit`
  or similar), and whether a 20 000-character email body (`limits.max-body-characters`) survives the export to Langfuse
  and to the LGTM stack.

### 6. What does `ClaimService` return?

- Whether the chat returns a whole `String` or a stream. This affects what the chat's dataset items would hold if task 02
  moves them onto the new capture.

## Key Points

- **Measure, don't infer from docs.** Every answer cites a test run or a source line.
- **Only `LangfuseExportTestProfile` and the bare `%test` group;** no new profile, even for the spike.
- **If a question needs an `internal` or reflective API,** say so. That needs an upstream issue and a documented
  workaround, as with `FlowSpanTypingProcessor` and quarkiverse/quarkus-flow#1122.

## Done When

- [x] [spike-results.md](spike-results.md) answers questions 1–6, each with its evidence.
- [x] The design in `PLAN.md` (*Proposed design*) is confirmed, or changes are proposed to the user (see spike-results.md → *Design impact*).
- [x] Throwaway code is deleted; nothing is committed to the feature branch.
- [x] `PLAN.md` is updated (Task Outcomes, and Key Decisions for anything the user decided).
