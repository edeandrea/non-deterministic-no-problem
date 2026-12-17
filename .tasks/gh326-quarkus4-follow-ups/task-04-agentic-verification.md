# Task 04 — Recheck agentic behavior on Quarkus LangChain4j 2.0

**Type** Framework verification and documentation

## Goal

Replace the 1.14.2 assumptions in the agentic notes with evidence from Quarkus LangChain4j 2.0.0 and the
application's actual LangChain4j and Flow dependencies.

## What to Do

Run the existing tests with their WireMock-backed AI services. Keep the shared test profiles and real agent
topology. Verify the loaded versions with the [bootstrap check](task-03-flow-reproducers.md), including the
resolved `langchain4j-agentic` version, which can carry a beta suffix.

```bash
tests=ClaimsMailboxAgentTests,ClaimExtractionWorkflowTests,FailedAgenticSystemTests,IntakeSpanPropagationTests
./mvnw -B test -Pollama -Dtest="$tests"
./mvnw -B test -Pollama-openai -Dtest="$tests"
```

### Model selection

Inspect the 2.0.0 agentic and core deployment processors. Identify which one reads the `@Agent` method's
`@ModelName("claim-intake")` and which reads `@RegisterAiService(modelName = "claim-intake")`. Check both
the selected provider and the actual model request. A passing test with both annotations proves that combination works.

To establish whether each annotation is still necessary, use a disposable copy with one change per clean run.
Move the classifier's `@ModelName` to the interface, then separately try omitting only the registration's
`modelName`. Keep the statelessness settings. Under `-Pollama`, check for build ambiguity or routing away from
the stubbed intake model. Block external model traffic during these experiments. Record the evidence for each claim.

### Status tool and invocation parameters

Trace `ClaimsMailboxAgent.scopeStatusToolToMatchedClaim` through the root's `@BeforeCall` to
`ClaimFollowUpAgent.answerClaimEmail`. Check `ClaimsMailboxAgentTests` for both of these behaviors.

- `aFollowUpOnAClaimPastTheIntakeIsAnsweredFromTheMatchedClaimOnly` verifies the matched claim supplies the
  answer even when the email asks for another claim.
- `theStatusToolTakesNoArgumentFromTheModel` verifies the tool schema exposes no model-selectable claim.

Confirm that `InvocationParameters` comes from the execution context and stays out of the prompt. Inspect the
captured request and the agentic parameter binding code before describing the mechanism.

### Error handling and spans

Compare the invalid-date fallback in `ClaimExtractionWorkflowTests` when called directly with
`ClaimsMailboxAgentTests.aDateTheModelNeverCorrectsIsStillTreatedAsMissingUnderTheRoot`. In a disposable copy,
remove only the root's error-handler delegation and repeat both cases. Record which handler ran and whether
the nested workflow still recovered.

Check that `FailedAgenticSystemTests` leaves no stranded runs or blocked worker threads. Review
`IntakeSpanPropagationTests` for concurrent run isolation, shared conversation IDs and nested failure spans
across the two independent boots. Keep the earlier multi-boot CI results as supporting evidence.

## Files/Areas

- [Intake agents](../../src/main/java/org/parasol/intake/agent) and [agent tests](../../src/test/java/org/parasol/intake/agent)
- [IntakeSpanPropagationTests](../../src/test/java/org/parasol/intake/observability/IntakeSpanPropagationTests.java)
- [CLAUDE.md](../../CLAUDE.md) under Agentic gotchas, plus affected comments and Javadoc

## Key Points

Keep negative experiments out of the deliverable. Preserve the current model names, tool boundary and error
behavior. If evidence contradicts a historical rule, update the rule and identify any separate code cleanup.

## Done When

- [x] Each model annotation has a documented role and evidence for whether it is required.
- [x] The tool's scope, invocation parameter binding and nested error handling have been checked.
- [x] Both profiles' agent and span results are recorded in [PLAN.md](PLAN.md#outcomes).
- [x] The notes distinguish observed behavior from historical workarounds, and no experiment remains in the app.

See the [results and separate cleanup candidates](PLAN.md#task-04--agentic-verification).
