# Issue #326 — Restore a single Playwright boot and verify LGTM after the Quarkus 4 upgrade

## Your Mission

Finish the verification left by [#301](https://github.com/edeandrea/non-deterministic-no-problem/issues/301).
The Java 25 builds pass, but the five UI classes each boot Quarkus separately and packaging ignores two LGTM
settings. Restore one UI boot per Maven profile, keep development metrics flowing exactly once, and document
what the upgraded Flow and LangChain4j versions actually do.

- **GitHub issue** [#326](https://github.com/edeandrea/non-deterministic-no-problem/issues/326)
- **Plan file** `.tasks/gh326-quarkus4-follow-ups/PLAN.md`
- **Tasks directory** `.tasks/gh326-quarkus4-follow-ups/`

## Task Plan

- [x] [Task 01 — Restore Playwright boot sharing](task-01-playwright.md)
- [x] [Task 02 — Scope LGTM settings to development and check OTLP delivery](task-02-lgtm-configuration.md)
- [x] [Task 03 — Run the Flow reproducers against the application versions](task-03-flow-reproducers.md)
- [x] [Task 04 — Recheck agentic behavior on Quarkus LangChain4j 2.0](task-04-agentic-verification.md)
- [x] [Task 05 — Reconcile documentation and verify both complete builds](task-05-docs-and-verification.md)

## Execution Steps

1. Read [CLAUDE.md](../../CLAUDE.md), [CODE_STANDARDS.md](../../CODE_STANDARDS.md), the shared context below,
   and the first unchecked task. Check the versions in [pom.xml](../../pom.xml) against the baseline.
2. Run the task's checks on Java 25 with the Maven wrapper. Use Podman for local containers. Keep full logs
   outside `target/` so the next `clean` preserves them.
3. Update affected documentation alongside the change. Check each **Done When** item against evidence.
4. Record the outcome, date, revision, commands and any remaining limitations below. Check the task here when
   its criteria hold. Review later tasks for assumptions changed by the result.

## Shared Context

### Baseline

At [`1a196e7`](https://github.com/edeandrea/non-deterministic-no-problem/tree/1a196e70a8c19434bd735064a843f34eb21b956f),
the application uses Quarkus 4.0.2, Quarkus LangChain4j 2.0.0, LangChain4j 1.25.0, Flow 2.0.0-CR1 and
Quarkus Playwright 4.0.1. The following counts come from the application startup and shutdown lines in the
GitHub Actions logs. All five UI classes passed in every job.

| CI run | Playwright | Ollama UI boots | Ollama OpenAI UI boots | LGTM warnings per job during packaging |
| --- | --- | --- | --- | --- |
| [Upgrade #321][upgrade] | 4.0.0 | [1][old-ollama] | [1][old-openai] | 2 |
| [After #324][after] | 4.0.1 | [5][new-ollama] | [5][new-openai] | 2 |

[upgrade]: https://github.com/edeandrea/non-deterministic-no-problem/actions/runs/48881491454
[after]: https://github.com/edeandrea/non-deterministic-no-problem/actions/runs/49288099341
[old-ollama]: https://github.com/edeandrea/non-deterministic-no-problem/actions/runs/48881491454/job/150323962184
[old-openai]: https://github.com/edeandrea/non-deterministic-no-problem/actions/runs/48881491454/job/150323961676
[new-ollama]: https://github.com/edeandrea/non-deterministic-no-problem/actions/runs/49288099341/job/151648049300
[new-openai]: https://github.com/edeandrea/non-deterministic-no-problem/actions/runs/49288099341/job/151648048706

### Key Decisions

- Keep Quarkus Playwright **4.0.1** on Quarkus **4.0.2**. Use the [`@UiPlaywright` wrapper](../../src/test/java/org/parasol/ui/UiPlaywright.java)
  on the existing base class with `MATCHING_RESOURCES` and default browser arguments. Keep `UiTestProfile`.
  Remove the wrapper once a release shares a boot for identical settings, isolates different settings and
  leaves unrelated tests free of Playwright.
- Keep the LGTM dependency in `provided` scope. Supply the two settings to the Maven dev process and keep the
  OpenShift image in sync. Preserve the [#290](../07-gh290-unrecognized-config-keys/PLAN.md) zero-warning requirement.
- Run the external reproducers in a disposable checkout. Keep all application dependency pins.
  The conditional WireMock and Flow BOM follow-ups stay in
  [#286](https://github.com/edeandrea/non-deterministic-no-problem/issues/286).

### Caveats

- The upgrade run still used `args = {}`. In a full build, Quarkus may announce the first UI class before it
  stops the preceding profile. Check the order of events again in task 05.
- The two LGTM warnings predate the Playwright upgrade. A quiet package build alone says nothing about dev mode.
  Both Ollama profiles run `quarkus:dev` with `prod` in their active configuration profiles.
- `IntakeSpanPropagationTests` already passed across multiple CI boots. Task 03 covers the external
  reproducers separately. Task 04 checks the application's agents and spans under both Maven profiles.

## Outcomes

Record concise results here as each task runs. Include stable links or short, sanitized excerpts so the findings
remain useful after local logs expire.

| Task | Evidence to record | Result |
| --- | --- | --- |
| 01 | UI class totals, startup and shutdown sequence by profile, wrapper removal condition | [Passed](#task-01--playwright-boot-sharing) |
| 02 | Dev commands, image, datasource, targets, metric samples and endpoint status | [Passed](#task-02--lgtm-configuration-and-otlp-delivery) |
| 03 | Reproducer revision, loaded versions, compatibility edits and results per issue | [Passed](#task-03--flow-reproducers) |
| 04 | Verified agentic behavior, supporting tests and any changed constraints | [Passed](#task-04--agentic-verification) |
| 05 | Both build totals, UI boot counts, warning counts and links for #326 | [Passed](#task-05--full-builds) |

### Task 01 — Playwright boot sharing

On 2026-12-17, using the working tree based on `1a196e7`, Temurin 25.0.5.1 and local Ollama, I ran the
[focused commands](task-01-playwright.md#what-to-do) with `@UiPlaywright` and the unchanged `UiTestProfile`.

| Maven profile | Quarkus 4.0.2 started (EST) | Last class finished (log line) | Only shutdown (EST) | Exit |
| --- | --- | --- | --- | --- |
| `-Pollama` | 14:35:34 (336) | 6176 | 14:37:12 (6244) | 0 |
| `-Pollama-openai` | 14:38:04 (339) | 6478 | 14:39:40 (6546) | 0 |

Each log showed one `parasol-app 1.0 on JVM (powered by Quarkus 4.0.2) started` during `ClaimImagesPageTests`
and one `parasol-app stopped` after the Roundcube summary. Both runs passed all 23 tests in the same order,
with zero failures, errors or skips. The class totals were `ClaimImagesPageTests` (4), `ClaimReviewPanelPageTests`
(7), `ClaimsDetailPageTests` (4), `ClaimsListPageTests` (5) and `RoundcubeClaimIntakeE2ETests` (3).
Each run also passed 82 Jest tests across five suites and produced 28 nonempty WebM videos in `target/playwright`.
Both logs include SMTP late replies, and the Ollama log includes a WebSocket connection reset. Neither interrupted
the tests. See [task 05](#task-05--full-builds) for the UI group alongside the other test profiles.

I separately ran two classes extending the same Playwright base class with
`./mvnw -B -f <variant>/pom.xml clean test -Dtest=FirstPageTests,SecondPageTests`. Both empty and default
arguments gave one boot on Playwright 4.0.0 and two on 4.0.1. Quarkus 4.0.2 already compares arrays by content.
The second boot came from 4.0.1's class restriction. With the wrapper, both tests passed on one boot.
Adding `DifferentSettingsTests` and `UnrelatedTests` to that run gave four passes on three boots. The custom
selector worked and the unrelated test received no browser context. Keep the wrapper until the extension
itself meets all three sharing and isolation conditions above.

### Task 02 — LGTM configuration and OTLP delivery

On 2026-12-17, using the working tree based on `1a196e7` and Temurin 25.0.5.1, I reproduced both
`Unrecognized configuration property` warnings during `quarkus:4.0.2:build` with
`./mvnw -B -ntp -Pollama -DskipTests package`. The two names were `quarkus.observability.lgtm.image-name`
and `quarkus.observability.lgtm.force-scraping`. Both are `BUILD_TIME` properties in the 4.0.2
`quarkus-observability-devservices` config model. Running `./mvnw -Pollama quarkus:dependency-tree` with
`-Dmode=dev` included the provided LGTM extension and its deployment and config artifacts. With
`-Dmode=prod` all three were absent. The plugin descriptor lists `environmentVariables` for `dev` and
omits it for `build`. Moving the settings into that parameter also covers dev launches with `prod` active.

For each of `-Pollama` and `-Pollama-openai`, `./mvnw -B -ntp <profile> help:effective-pom` showed the
image and scrape settings alongside the original `quarkus.profile` and `parasol.dev-seed.enabled=true`.
Both `./mvnw -B -ntp <profile> -DskipTests package` runs passed with zero unrecognized keys or properties.
The Micrometer warning about having both registries remains visible. The target and series checks below
distinguish registry availability from duplicate delivery.

**Timer units.** Quarkus 4.0.2's `MicrometerOtelBridgeBeanCreator` calls `setBaseTimeUnit(TimeUnit.SECONDS)`.
The proposed `http_server_requests_milliseconds_count` returned no data. The OTLP series was
`http_server_requests_seconds_count{service_name="parasol-app",method="GET",uri="/api/db/claims",status="200"}`.
The corresponding scrape endpoint lacks the service labels. Both dashboards now use seconds, including
`guardrail_timed_percentile_seconds`. Before adding `DashboardTimerFilter`, the model, AI service and workflow
duration histograms had only `le="+Inf"`. The new finite buckets cover 0.01–600 seconds for AI calls
and 1–604800 seconds for workflows. The intake's own buckets are unchanged.

**Dev checks.** Each launch used local Ollama with a fresh PostgreSQL Dev Service
(`QUARKUS_DATASOURCE_DEVSERVICES_REUSE=false`) and a five-second OTLP interval
(`QUARKUS_OTEL_METRIC_EXPORT_INTERVAL=5s`). For `-Pollama` I disabled the Ollama Dev Service so the app
used the installed models. For both OpenAI client runs I used placeholder OpenAI and Cohere keys,
disabled Langfuse evaluator initialization and session scoring, and used Ollama's local OpenAI endpoint.
For plain `dev` I supplied the same four chat model URLs and names and the embedding URL and name as
`%ollama-openai` through environment variables. These overrides were local to the verification processes.

I checked `podman ps` before and after startup and matched `podman inspect` creation times, IDs and
mapped Grafana ports to the logs. Each new container ran `docker.io/grafana/otel-lgtm:0.38.1`.
Grafana 13.2.4 reported `database=ok` at `/api/health`. The `prometheus` datasource answered `vector(1)`
through `/api/datasources/proxy/uid/prometheus/api/v1/query`. Both `parasol-claim-intake` and
`parasol-ai` loaded by UID. All 38 intake and 11 AI queries executed with the time and selector variables
expanded. Some series require additional events, such as a review decision, before they show values.

| Dev command | Profiles logged | Container / Grafana port | Targets | HTTP count | Last sample (EST) | G1 Old Gen bytes |
| --- | --- | --- | --- | --- | --- | --- |
| `./mvnw quarkus:dev` | `dev` | `aa5b3e6dd25d` / 34391 | 0 | 1 → 4 | 15:01:32.674 | 279104936 |
| `./mvnw -Pollama quarkus:dev` | `prod,ollama` | `a4ebcc0853c7` / 35133 | 0 | 1 → 4 | 15:05:20.279 | 256082032 |
| `./mvnw -Pollama-openai quarkus:dev` | `prod,ollama-openai` | `592c116cb00f` / 36659 | 0 | 1 → 4 | 15:08:26.365 | 270167112 |

In every run, `GET /q/metrics` and each `GET /api/db/claims` returned HTTP 200. After the first export
I sent three more claims requests. The counter increased by exactly three on one series. The proxy's
`/targets` returned empty active and dropped target lists before and after traffic, so there were no app
job names or scrape URLs. Querying `jvm_memory_used_bytes` with and without `service_name="parasol-app"`
gave the same six series, one per `(id, area)`. The table uses `timestamp()` for the second export and
the sample for `id="G1 Old Gen",area="heap"`. All three dev logs had zero unrecognized keys or properties.

The `-Pollama-openai` model latency panel returned p50 2.13 s and p95 8.00 s. All three runs exported
finite model, AI service and workflow boundaries. With no increase during the selected interval,
`histogram_quantile` can still return `NaN`. One sample email in plain dev exhausted the incident details
guardrail's retries with the local model. Native Ollama logged a late SMTP reply. Neither affected delivery.

`./mvnw -B -ntp -Pollama -Dquarkus.langchain4j.ollama.devservices.enabled=false -Dtest=DashboardTimerFilterTests,GrafanaDashboardTests,IntakeMetricsTests,IntakeArchTests,CodingConventionArchTests,DomainBoundaryArchTests test`
passed 74 tests with no failures, errors or skips. Task 05 covers the full builds.

### Task 03 — Flow reproducers

On 2026-12-17, I ran [quarkus-flow-reproducers at `1d4d3a5c6ba9c7afbd86d6115ca6ea916cde6413`](https://github.com/edeandrea/quarkus-flow-reproducers/tree/1d4d3a5c6ba9c7afbd86d6115ca6ea916cde6413)
in a disposable checkout. Its `./mvnw -version` reported Maven 3.10.0 and Temurin 25.0.5.1.
`./mvnw -B clean test` passed all five tests with zero failures, errors or skips. None of the three
reported failures recurred. The application BOM and upstream repository are unchanged.

**Harness changes.** I edited the disposable POM directly, importing the application's BOMs in order
(Quarkus platform 4.0.2, LangChain4j 1.25.0, Quarkus LangChain4j 2.0.0, Flow 2.0.0-CR1 and Quarkus
AI Telemetry 0.11.1). The Quarkus Maven plugin uses the platform version. I removed the three explicit
Flow extension versions and replaced `quarkus-junit5` with `quarkus-junit`. The first build stopped at
compilation because `io.serverlessworkflow` was missing. Changing six imports to `cloud.openworkflow.sdk`
in `TracingFlow`, `ParallelExecutorFlow`, `ReviewFlow` and `Issue1058CancelSpanTests` was sufficient.
The rerun kept compiler release 21, Surefire 3.6.0, all assertions, the local `FakeOpenAiResource` and
`InMemorySpanExporter`.

The [bootstrap check](task-03-flow-reproducers.md#what-to-do) on the successful run and the application's
existing test model at `1a196e7` with tasks 01–02 applied gave identical versions. I also compared both
Flow integrations and the workflow SDK.

| Artifact | Both test bootstrap models |
| --- | --- |
| `quarkus-core` | 4.0.2 |
| `langchain4j` | 1.25.0 |
| `langchain4j-agentic` | 1.25.0-beta35 |
| `quarkus-langchain4j-agentic` | 2.0.0 |
| `quarkus-flow`, `quarkus-flow-langchain4j`, `quarkus-flow-opentelemetry` | 2.0.0-CR1 |
| `openworkflow-impl-core` | 8.0.0-CR2 |

- [#1056](https://github.com/quarkiverse/quarkus-flow/issues/1056) · `Issue1056TraceContextTests` (3/3).
  Inside `runAgents`, `Span.current()` and `task.execute` both had ID `4bc280c28af0d00d`. The plain
  run and the run that re-entered the task span each exported 24 spans in one trace. Both included
  `tracing-flow`, its generated `intake-agents` and `extraction-agent` workflows and all three AI service
  calls (classify, details and summarize).
- [#1057](https://github.com/quarkiverse/quarkus-flow/issues/1057) · `Issue1057ParallelExecutorTests` (1/1).
  Both branches completed and `extract` returned `{"value":"ok"}`. The test checks for exceptions only.
  In a second disposable copy I logged submissions to the original context-wrapped virtual thread executor.
  `./mvnw -B clean test -Dtest=Issue1057ParallelExecutorTests` passed with two submissions.
- [#1058](https://github.com/quarkiverse/quarkus-flow/issues/1058) · `Issue1058CancelSpanTests` (1/1).
  All ten canceled waiting instance IDs had a `workflow.execute review-flow` span. Each of the ten traces
  also had `workflow.create review-flow` and `task.execute waitForDecision` (30 spans total).
  Flow logged `No taskInstanceContext was found` once per cancellation. In the observed order, workflow
  cancellation came first. The CR1 listener calls `ensureAllTaskSpansAreClosed`, which ends the task
  spans and clears their contexts before the task cancellation callback looks one up.

### Task 04 — Agentic verification

On 2026-12-17, I ran the [four focused test classes](task-04-agentic-verification.md#what-to-do) on the working
tree based on `1a196e7` with Temurin 25.0.5.1, Maven 3.10.3 and placeholder API keys. Both
`./mvnw -B test -Pollama -Dtest="$tests"` and `./mvnw -B test -Pollama-openai -Dtest="$tests"` exited 0.
Each started Quarkus once with the shared test profile and real agents. The [bootstrap check](task-03-flow-reproducers.md#what-to-do)
after each run confirmed Quarkus 4.0.2, Quarkus LangChain4j core and agentic 2.0.0 (including both deployment
artifacts), LangChain4j 1.25.0, `langchain4j-agentic` **1.25.0-beta35** and Flow 2.0.0-CR1 including its
LangChain4j and OpenTelemetry integrations.

| Profile and start time (EST) | ClaimsMailboxAgentTests | ClaimExtractionWorkflowTests | FailedAgenticSystemTests | IntakeSpanPropagationTests | Failed / errors / skipped |
| --- | ---: | ---: | ---: | ---: | --- |
| `-Pollama` 15:20:04 | 11 | 12 | 2 | 4 | 0 / 0 / 0 |
| `-Pollama-openai` 15:21:18 | 11 | 12 | 2 | 4 | 0 / 0 / 0 |

**Model selection.** In each run `OpenAiRecorder` selected Chat Completions for `claim-intake`.
WireMock received 179 local `POST /v1/chat/completions` requests per profile, all with
`"model": "claim-intake-model"`, including 39 classifier requests. The `%test` override also applies with
native Ollama on the classpath.

I ran `./mvnw -B -o clean test -Pollama` in separate copies with one classifier edit each, keeping both
statelessness settings. I selected `ClaimsMailboxAgentTests#anUnmatchedNewClaimIsExtractedWithOneStatelessUserMessagePerRequest`.
The unnamed OpenAI client, `claim-intake` and `parasol-chat` used the test WireMock URLs. I disabled Ollama
Dev Services and pointed all Ollama and remaining OpenAI clients at `http://127.0.0.1:1`. With no default
provider, both edits failed before any model request in `BeansProcessor.handleProviders` with
`multiple available providers` (`ollama,openai`). To observe routing I repeated each clean run with
`-Dquarkus.langchain4j.chat-model.provider=openai -Dquarkus.langchain4j.openai.chat-model.model-name=default-probe`.

| Classifier change | Processor behavior in 2.0.0 | WireMock with the default provider set |
| --- | --- | --- |
| Move `@ModelName` to the interface | `AgenticProcessor.extractModelName` inspects the `@Agent` method. A missing name selects the default agent model. | Classifier used `default-probe`, extraction used `claim-intake-model` three times. The model assertion failed. |
| Omit only `@RegisterAiService.modelName` | Core's `AiServicesProcessor.chatModelName` requests the default bean for registration. The method still selects the named agent model. | All four requests used `claim-intake-model`. The test passed. |

Keep both names for this build. A ClickHouse port collision prevented the first default-provider run of
the interface variant from booting. The table uses its clean retry. Separately, source inspection of
`AgenticProcessor.outputKeyItems` showed that `markRootAgentParametersAsUserProvided` runs independently
of the CDI injection-point scan. The old root-injection requirement is obsolete.

**Status tool.** `ClaimsMailboxAgent.scopeStatusToolToMatchedClaim` runs at `@BeforeCall` and writes
`ClaimStatusTools.scopedTo(matchedClaim)` under `InvocationParameters.class` in the execution context.
`AgentUtil.parameterName` recognizes the type. `agentInvocationArguments` reads `executionContextAs` and
fills the positional argument of `ClaimFollowUpAgent.answerClaimEmail`, skipping the named argument map.
`AgenticProcessor.validateAgenticParameterTypes` exempts it from output-key checks and
`AiServicesProcessor.isParameterAllowedAsTemplateVariable` excludes it from the prompt.

In `aFollowUpOnAClaimPastTheIntakeIsAnsweredFromTheMatchedClaimOnly`, the initial system and user messages
contained the customer's request for `CLM01005045` without the matched number or invocation parameters.
`theStatusToolTakesNoArgumentFromTheModel` verified the single `findClaimStatus` tool with empty properties.
The second request showed arguments `{}` and a tool result for `CLM01001009` with the supplied status in
each case (`New`, `In Process`, `Denied`).

**Error handling.** I traced both `treatUncorrectedDatesAsMissing` methods with JDK 25 Flight Recorder
(`jdk.MethodTrace`) in a clean control and a copy with only the root's `@ErrorHandler` annotation removed.
Both ran the classifier test above, the tool schema test and both `aDateTheModelNeverCorrects*` tests
under the same isolated `-Pollama` settings. In both copies direct extraction invoked the extraction
handler and marked only the date missing. In the control, the nested call reached the extraction method
through the root handler and retained Elm Street. Without the root annotation, neither handler ran for
the nested call. Only that test errored with `AgentInvocationException` caused by `OutputGuardrailException`.
`PlannerBasedInvocationHandler.currentAgenticScope` reuses the root scope. Its default recovery rethrows.
This explains the expected build warning about the nested handler. Keep the delegation.

**Cleanup and spans.** Classifier and nested extraction failures left no new persisted generated runs or
workers in `AgenticFlow.executeAgent`. Each boot ran two successive batches of eight concurrent runs.
Each batch had 104 generated workflow spans and 96 AI spans under them. The second batch used fresh IDs.
A claim's emails and review decision shared a conversation ID across traces. Unrelated emails had distinct IDs.
All four span reports per boot showed zero gaps and zero mixed traces. The nested failure ended the intake,
mailbox, router and extraction workflow spans with `ERROR` and an exception on each. Flow also logged the
[task 03 cancellation warning](#task-03--flow-reproducers) three times per boot. These results supplement
the [earlier CI boots](https://github.com/edeandrea/non-deterministic-no-problem/issues/326) on
[Ollama][new-ollama] and [Ollama OpenAI][new-openai].

**Separate cleanup candidates.** Two more disposable checks used the same offline clean test command
and local model endpoints. Neither changed the application.

- With `-Dquarkus.flow.validation.input.enabled=true` under `-Pollama`, `ClaimsMailboxAgentTests` and
  `ClaimExtractionWorkflowTests` passed 23/23. CR1's `JandexMethodInputJsonSchema` recognizes `@JsonValue`.
  Check the other workflows before removing the application-wide override.
- With `MonitoredAgent`, `AgentMonitorConfigurer` and its retention test restored together,
  `-Dtest=AgentMonitorConfigurerTests,IntakeSpanPropagationTests` passed 6/6 on each profile, with no
  `No ongoing parent invocation found` and zero gaps or mixed traces. In beta35, `ComposedAgentListener.notifyEach`
  continues after a listener throws a runtime exception. The [restoration checks](#agent-monitor-restoration)
  also exercised direct extraction in the same boot and inspected the Dev UI.

### Task 05 — Full builds

On 2026-12-17, before the [monitor restoration](#agent-monitor-restoration), I ran
`./mvnw -B clean verify -Pollama` and `./mvnw -B clean verify -Pollama-openai`
from the application root with the #326 changes based on [`1a196e7`](https://github.com/edeandrea/non-deterministic-no-problem/tree/1a196e70a8c19434bd735064a843f34eb21b956f).
`./mvnw -version` reported Maven 3.10.3 and Temurin 25.0.5.1. The [verification commands](task-05-docs-and-verification.md#verify-the-complete-maven-lifecycle)
use the CI placeholder keys and local Ollama with `granite4:micro`, `qwen3:4b` and `snowflake-arctic-embed`.
Only the native build set `QUARKUS_LANGCHAIN4J_OLLAMA_DEVSERVICES_ENABLED=false`.

I checked both test bootstrap models. They match the [Flow reproducer versions](#task-03--flow-reproducers)
and include Quarkus Playwright 4.0.1 and Quarkus AI Telemetry Langfuse 0.11.1. Only the native model
includes `quarkus-langchain4j-ollama`. The 4.0.1 annotation still defaults
to `--disable-gpu` and restricts the resource to each class. The wrapper keeps the argument and changes
the resource scope.

| Profile | Surefire total | Passed | Failed / errors / skipped | UI boots / total boots | Unrecognized keys / properties | Packaging / success lines | Exit |
| --- | ---: | ---: | --- | --- | --- | --- | ---: |
| `-Pollama` | 735 | 733 | 0 / 0 / 2 | 1 / 3 | 0 / 0 | 180164 / 180272 | 0 |
| `-Pollama-openai` | 735 | 732 | 0 / 0 / 3 | 1 / 3 | 0 / 0 | 149216 / 149324 | 0 |

I checked all 121 Surefire XML reports per build against the logs. Both skipped `DriftDetectionTests`
and the opt-in `ClaimsMailboxConcurrencyTests`. Only the OpenAI-compatible build skipped
`NotificationServiceTests.emailSendsWhenUserExists` because Granite reflows the required closing text.
Both ran `quarkus:4.0.2:build` and Failsafe verification. Failsafe found no additional tests.
All four span reports per build showed zero gaps and zero mixed traces.

**Boot sequence.** Line numbers in each complete log include both stdout and stderr. The first UI
announcement precedes the previous profile's shutdown. The next start belongs to the UI group.

| Profile | Default start → stop | Langfuse start | First UI announcement → Langfuse stop | UI start | Five UI summaries in order | UI stop |
| --- | --- | --- | --- | --- | --- | --- |
| `-Pollama` | 521 → 126731 | 166826 | 173630 → 173634 | 173724 | 173750, 177270, 177345, 177348, 179693 | 180132 |
| `-Pollama-openai` | 517 → 129893 | 135582 | 142473 → 142477 | 142570 | 142617, 146253, 146319, 146322, 148745 | 149184 |

Each UI boot lasted through all 23 passes, in order, with no intervening stop or restart.
`ClaimImagesPageTests` ran 4, `ClaimReviewPanelPageTests` 7, `ClaimsDetailPageTests` 4,
`ClaimsListPageTests` 5 and `RoundcubeClaimIntakeE2ETests` 3. Each build also passed 82 Jest tests
in five suites. I saved the logs, reports and videos outside `target` before the next clean.
Both sets had the same 28 filenames and nonempty WebM headers, including the three Roundcube recordings.

**Warning review.** The zero count above covers both spellings of unrecognized configuration warnings.
Other messages remain visible. In profile order, the logs had 9 and 10 Maven `[WARNING]` lines
(including the skip summaries) and 2,438 and 2,433 timestamped `WARN` or `WARNING` lines.

- Packaging computes the application's module name, reports the [nested error handler](#task-04--agentic-verification)
  and detects both metrics registries. The [dev checks](#task-02--lgtm-configuration-and-otlp-delivery)
  measured one OTLP series and no scrape targets with both registries present.
- The Maven profiles override the shared Surefire and Failsafe `argLine`, dropping `@{argLine}`.
  Quarkus warns it cannot inject JVM options and reports missing module access. The JDK also reports
  dynamic Byte Buddy loading, class sharing and JLine native access. Quinoa is disabled outside the UI
  test profile. npm flags seven packages with install scripts and webpack reports bundle sizes.
- The [Langfuse export profile](../../src/test/java/org/parasol/testing/LangfuseExportTestProfile.java)
  enables OTLP with LGTM off. Its final metrics export to `localhost:4318` was refused, as in base CI.
  The UI profile's background chat lookups use `localhost:0`. The default profile can time out waiting
  for observations with export off. The separate Langfuse ingestion tests check actual delivery.
- The root `quarkus.tls.trust-all=true` setting triggers TLS, mailer and exporter warnings. Agroal
  reports open connections at commit during workflow execution (2,272 per run). Both also occur in base CI.
  The [Flow cancellation warning](#task-03--flow-reproducers) concerns the review wait (68 and 67 occurrences). Direct sentiment
  reassessment triggers the standalone agent warning. The mailbox tests use a subsecond refresh.
- Failure-path tests exercise retries, duplicate database keys, invalid seed images, mailbox outages,
  observer failures and review recovery. SMTP also logged late replies. During `ClaimImagesPageTests`,
  the chat WebSocket logged a connection reset on native Ollama and an inactive session context in
  `@OnTextMessage` on Ollama OpenAI. Neither failed a test. Their underlying causes remain open.

**CI comparison.** On the base revision the
[Ollama job](https://github.com/edeandrea/non-deterministic-no-problem/actions/runs/49538927270/job/152522580515)
started the UI five times and failed `LangfuseDatasetSampleLoaderTests.datasetPaginationWorks`.
The [Ollama OpenAI job](https://github.com/edeandrea/non-deterministic-no-problem/actions/runs/49538927270/job/152522581178)
failed to download Maven 3.10.3. Neither reached packaging. Both local runs passed the pagination test.

### Agent monitor restoration

On 2026-12-17 I restored `ClaimsMailboxAgent extends MonitoredAgent`, `AgentMonitorConfigurer` and
the retention test together. LangChain4j 1.25.0 includes [#6955](https://github.com/langchain4j/langchain4j/pull/6955)
and [#6914](https://github.com/langchain4j/langchain4j/pull/6914). The narrower task 04 tests missed
a separate problem when running direct and nested extraction in one JVM.

**Reproduction.** On both profiles the 64-test run passed, yet each log contained 90
`No ongoing parent invocation found` errors. They started in `ClaimExtractionWorkflowTests` and
continued in the subsequent retention and span tests. Running only the retention and span tests
produced no errors. In Quarkus LangChain4j 2.0.0, `QuarkusSubAgentResolver` obtains the leaf agents
from CDI. The direct and nested workflows shared those application-scoped agents, including their
inherited listeners. Direct extraction sent events to the mailbox monitor without its parent invocation.
The listener errors did not prevent Flow from propagating spans, so even a clean span report missed them.

**Change.** Giving the three extraction agents `@Dependent` scope isolates their listeners per parent.
The disposable comparison passed all 39 tests with zero listener errors. `IntakeArchTests` now checks
the scope. The startup observer sets retention to zero before the inbox watcher starts outside dev mode.

**Regression checks.** With the task 05 environment, I ran `./mvnw -B -o test -P"$profile" -Dtest="$tests"`
with each of `ollama` and `ollama-openai`. Both passed 84 tests with zero failures, errors or skips.
The following selection exercises direct extraction, the monitored root, reviewer sentiment and the
architecture rules in the same test suite.

```bash
tests=AgentMonitorConfigurerTests,IntakeSpanPropagationTests,FailedAgenticSystemTests,ClaimsMailboxAgentTests,ClaimExtractionWorkflowTests
tests+=,IntakeArchTests,IntakeTestArchTests,CodingConventionArchTests,DomainBoundaryArchTests,ClaimReviewResourceTests
```

A third boot under `-Pollama` ran `ClaimExtractionWorkflowTests`, `AgentMonitorConfigurerTests` and
`IntakeSpanPropagationTests` together. All 18 tests passed. The three boots had zero
`ListenerNotifierUtil` errors and zero missing parent invocations. All 12 span reports showed
zero gaps and zero mixed traces. Both `./mvnw -B -o -DskipTests package -Pollama` and
`./mvnw -B -o -DskipTests package -Pollama-openai` passed with zero unrecognized keys or properties.

**Dev UI.** I ran `./mvnw -B -o -Pollama quarkus:dev` with local Ollama and a fresh PostgreSQL
Dev Service in a temporary copy. Quinoa, Easy RAG ingestion, Langfuse Dev Services, LGTM and OTLP export
were disabled for this check. Under **LangChain4j Agentic**, **Topology** showed `ClaimsMailboxAgent`.
**Executions** showed two successful sample email sessions. Expanding each showed the classifier,
router, extraction workflow and all three parallel agents.

Keep the three extraction agents `@Dependent` until an upstream release isolates inherited listeners.
