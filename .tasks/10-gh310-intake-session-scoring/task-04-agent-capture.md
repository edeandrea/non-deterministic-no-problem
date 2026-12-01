# Task 04: Agent Inputs and Outputs on Spans

**Type:** Feature

## Goal

Every agent's inputs and output are on a span, under the dataset name task 02 chose, so task 06 can build one dataset per
agent from them. That covers LLM-backed, deterministic and composite agents. If task 02 keeps datasets for AI services
that aren't agents, their arguments and result are on their span too.

## What to Do

1. **Design first.** Present the classes and every affected file in full, and wait for approval.
2. **An agentic adapter in `ai.scoring`** (package per task 02 and `ConversationLayeringArchTests`, for example
   `ai.scoring.conversation.agentic` or `ai.scoring.langfuse.otel`): a LangChain4j `AgentListener`, registered the way
   task 01 found (a root `@AgentListenerSupplier` on `ClaimsMailboxAgent`, `inheritedBySubagents() == true`, the bean
   selected by a string-keyed `@Identifier`, since the intake can't import `ai.scoring`):
   - `beforeAgentInvocation`: the agent's inputs, as JSON through the Quarkus `ObjectMapper`, minus what task 01 said
     to skip (`InvocationParameters`, managed parameters, the agentic scope).
   - `afterAgentInvocation`: its output.
   - **Which span (Key Decision 7, option (e), a workaround):** for a subagent, activate Flow's task context from
     `agenticScope.executionContext("flow.agent.context:" + agentId)` (an `io.quarkiverse.flow.internal`
     `FlowContextPropagator.Snapshot`) around the write, so the agent's own `task.execute` span is current whatever the
     listener order. For the root (no snapshot), write onto the current span, `task.execute runAgents`.
     - **Keep the internal API in one place**, one small class whose Javadoc says it is a workaround for
       quarkiverse/quarkus-flow#1183, with its delete condition (a released Flow with the public hook). List it in
       CLAUDE.md next to the other upstream-gated workarounds, and keep #286's entry in step.
     - **Fail safe:** no snapshot for a subagent (Flow renamed the key or the type) means nothing is written for it and
       one WARN is logged, never a write onto the wrong span. A test asserts every subagent found its snapshot, so a
       Flow upgrade that breaks it fails the build.
   - Both written as neutral attributes (named in this task). The agent's dataset name (per task 02) is written there
     too.
   - **It must never throw.** Catch everything, log at WARN and carry on: `ComposedAgentListener` stops at the first
     listener that throws (langchain4j/langchain4j#6913), and Flow's `FlowAgentContextListener` is in the same chain.
     Losing it broke span propagation once (see CLAUDE.md on `MonitoredAgent`).
3. **AI services that aren't agents: delivered by [#314](https://github.com/edeandrea/non-deterministic-no-problem/issues/314)**
   (Key Decision 8; this includes the chat's `ClaimService`). If #314 has landed, reuse its observer and only check the
   intake's AI services are covered; if not, this is what it builds: an observer of
   quarkus-langchain4j's AI service events (`STARTED` → `methodArguments()`, `COMPLETED` → `result()`) writing the same
   attributes onto the `langchain4j.aiservices.*` span, in `ai.scoring` for now. It skips AI services that are also
   agents, so nothing is recorded twice. Task 06 builds dataset items from these, so an item replays as the service call
   instead of a prompt that has to be parsed.
4. **Replace or adapt `AiServiceDatasetSpanProcessor`** so the dataset name comes from task 02's single naming type.
5. **Size:** cap or truncate per task 01's attribute limits, and say on the span when something was truncated.

## Files/Areas

- The new adapter and observer classes (package per task 02).
- `src/main/java/ai/scoring/langfuse/otel/AiServiceDatasetSpanProcessor.java`, `AiServiceAttributes.java`.
- Tests: a bare-`%test` `@QuarkusTest` driving the real intake agents against WireMock (`ChatStubs`), reading spans
  through `TestSpans`. A plain unit test for the listener's never-throw behavior.
- Docs: CLAUDE.md → *AI quality layer* (dataset naming) and *Conversation core* (adapters list).

## Key Points

- **No `@InjectMock`/`@InjectSpy` of an intake agent** (`IntakeTestArchTests`); the agents run as real beans against
  WireMock.
- **No new `@TestProfile`.**
- **`ScoringBoundaryArchTests`:** nothing here may reference `org.parasol`. An agent is identified only through what
  LangChain4j and Flow give.
- **The scoping stays out of the data.** The status tool's scoping is passed through `InvocationParameters` precisely so
  the model can't see or choose it, so it must never appear in a recorded input.

## Done When

- [ ] For one intake run of each kind (new claim, follow-up, unmatched not-a-claim), every agent that ran has its inputs,
  output and dataset name on a span: `EmailClassifierAgent`, the three extraction agents, `ClaimFollowUpAgent`,
  `UnmatchedEmailAgent`, `ClaimExtractionWorkflow`, `EmailRouter` and `ClaimsMailboxAgent`.
- [ ] `ClaimService.chat` and `ClaimResolver` have their method arguments and result on their `langchain4j.aiservices.*`
  span, and an AI service that's also an agent isn't recorded twice.
- [ ] No recorded input contains `InvocationParameters` or the agentic scope.
- [ ] Each subagent's I/O is on its own `task.execute` span (through Flow's snapshot) and the root's on `runAgents`, in
  several separate boots; a missing snapshot fails a test.
- [ ] The workaround class's Javadoc, CLAUDE.md and #286 all say it's a workaround for quarkiverse/quarkus-flow#1183.
- [ ] A listener that throws doesn't fail the run or break `IntakeSpanPropagationTests`.
- [ ] `IntakeSpanPropagationTests`, `IntakeTracingTests` and `*ArchTests` pass unchanged.
- [ ] CLAUDE.md is updated.
