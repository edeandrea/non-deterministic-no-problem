# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

**"Non-Deterministic? No Problem!"** is a demo application (Parasol Insurance) that shows how to
test and continuously evaluate non-deterministic AI systems.

It is a **single Quarkus application** (`org.parasol:parasol-app`, Java 25, Quarkus 4.0.2) with a React/PatternFly
frontend served via Quinoa. There are **no sub-modules** — one `pom.xml` at the root.

The Java source is split into two top-level packages representing two distinct concerns:

| Package | Concern |
|---|---|
| `org.parasol` | The insurance claims business application (claims REST API, AI chat bot, email notification, guardrails) |
| `ai.scoring` | The reusable AI-quality layer (Langfuse integration, session scoring, drift detection) |

`org.parasol` is organized **by domain first, then by layer** inside each domain:

| Package | Contents |
|---|---|
| `org.parasol.claim.model` | `Claim` (Panache entity, table `claims`), `ClaimImage` (table `claim_images`), `ClaimCorrespondence` (table `claim_correspondence`: every inbound email the intake accepted and every claim reply it sent, by unique `Message-ID`), `ClaimImageKind`, `ClaimImageContentType`, `ClaimCategory`, `IntakeClaimStatus` (the intake's status labels; `isIntakeOpen` is true for `Pending Review` / `Pending Information`), claim-number generation, the domain exceptions (`ClaimNotFoundException`, `ClaimImageNotFoundException`, `UnknownClaimCategoryException`, `UnsupportedClaimImageContentTypeException`) |
| `org.parasol.claim.rest` | `ClaimResource` (`/api/db/claims`), `ClaimImageResource` (`/api/db/claims/{id}/images`), `ClaimCorrespondenceResource` (`/api/db/claims/{id}/correspondence`), the `ClaimDetails` / `ClaimImageMetadata` / `CorrespondenceMessage` DTOs + `ClaimMapper` (MapStruct), `ClaimExceptionMappings` (Problem Details) |
| `org.parasol.claim.seed` | `ClaimImageSeeder` (attaches the sample images to the six seeded claims) |
| `org.parasol.chat.ai` | `ClaimService` (the chat-bot AI service) |
| `org.parasol.chat.model` | `ClaimBotQuery`, `ClaimBotQueryResponse` |
| `org.parasol.notification.service` | `NotificationService` (the `updateClaimStatus` `@Tool`) |
| `org.parasol.notification.ai` | `GenerateEmailService` |
| `org.parasol.notification.model` | `Email`, `ClaimInfo` |
| `org.parasol.notification.guardrail` | The four email output guardrails, their `GenerateEmailOutputGuardrail` base, `PolitenessService`, `StringUtils` |
| `org.parasol.intake` | The email claim intake ([#216](https://github.com/edeandrea/non-deterministic-no-problem/issues/216)). Only what every sub-package shares: `MissingItem` |
| `org.parasol.intake.config` | `IntakeConfig` (`parasol.intake.*`) |
| `org.parasol.intake.mailbox` | `ClaimsMailbox` (the `claims@parasol.com` IMAP mailbox: list, find by `Message-ID`, move between `MailFolder`s, `moveOldest`), `ClaimsInboxWatcher` (the IMAP IDLE watcher, a Mutiny pipeline on a virtual thread (`@VirtualThreads` executor): scans the INBOX, moves each email to `processing`, fires `EmailReceived`; `ClaimIntakeDispatcher` observes it), `InboxIdle` (its own IMAP session for IDLE), `InboundEmail` (with `receivedDate`, the IMAP INTERNALDATE, and `sizeBytes`) and its attachment records, `MailLoopGuard` (mail the intake never answers: what the parser flags as `InboundEmail.isAutomatic` (`Auto-Submitted`, `X-Autoreply`/`X-Autorespond`, `Precedence: bulk|junk|auto_reply|list`, `Return-Path: <>`, a `multipart/report`), a `MAILER-DAEMON`/`postmaster` sender, and mail from the claims address), `InboxDepthMonitor` (a `@Scheduled` job that measures the INBOX and fires `InboxDepthMeasured`; does nothing while the intake is off), the package-private MIME parser, HTML-to-text and quoted-text helpers |
| `org.parasol.intake.dispatch` | What happens to an inbound email before its run: `ClaimIntakeDispatcher` (`recover(email)` for what a previous instance left in `Processing`, with `ProcessingRecovery`; `submit(email)`: loop/duplicate/`Message-ID` checks, then a per-sender queue of immutable `SenderState`s; also the Flow status listener that drives the queue), `ClaimMatcher`, `CorrespondenceRecorder` and the package-private `ClaimReference` |
| `org.parasol.intake.failure` | The failure path: `IntakeFailureHandler` (**where the email is decides what its sender hears** — see Gotchas), the `IntakeFailureListener` (`onWorkflowFailed`) and `ProcessingProblemReplySender` |
| `org.parasol.intake.reply` | The intake's replies: `IntakeTemplates` (the fixed Qute mail templates, under `templates/IntakeTemplates/`), `IntakeReplySender` (blocking; subject prefix, `ThreadingHeaders` headers and `Auto-Submitted`; overloads with and without a claim number, no `Optional` parameters) `ReplyRecorder` (records a claim reply as an `OUTBOUND` `ClaimCorrespondence` row after it's sent) and `CustomerName` (who a reply greets) |
| `org.parasol.intake.model` | The intake's records that Flow persists and later steps read, a leaf every other intake package builds on: `IntakeRun` (input: ids only) and `IntakeState` (threaded through every step), the `EmailRequeued` event, `CorrespondenceText`, the review decision's contract between reviewer and run (`ReviewDecided` with its `REVIEW_DECIDED` CloudEvent type, `ReviewDecision`, `ReviewOutcome`, `ReviewedFields`), `IncidentDetails`, `ClaimExtraction` (JSON-safe: ISO date/time strings, no `Optional`), the sealed `IntakeOutcome`, `MatchedClaim` (`none()` rather than `null`), `EmailType`, `ClassifiedOutcome` (the root agent's return: the outcome plus the classifier's label), `ClaimResolver`'s `PendingClaim` / `ClaimResolution`, and the `ClaimIntakeState` entity (the intake's bookkeeping about a claim, kept off `Claim`) |
| `org.parasol.intake.workflow` | `ClaimIntakeFlow` (the whole intake as one quarkus-flow workflow, `claim-intake`; the only place with side effects; `newRun(IntakeRun)` is the one place a run is created, with its conversation id as instance metadata), the `AgentStep` and `ClaimMatchingSteps` steps, and what starts or cancels runs through the flow, next to it: `SupersedeStep`, `ReviewReclaimer` (hands every review whose run is gone to a new run on startup) and `ReviewRecoverer` (hands a faulted run's review to a new run). The records a run carries are in `intake.model` |
| `org.parasol.intake.workflow.policy` | `PolicyCheckStep` and its package-private `SameCustomerRule` (same customer) and `PolicyNumbers` (generated `AC-` numbers) |
| `org.parasol.intake.workflow.outcome` | `ApplyOutcomeStep` (persists a new claim or a merged reply) and its helpers `ClaimFields` and the package-private `InceptionDates` |
| `org.parasol.intake.workflow.review` | `ReviewDecisionSteps` (the review wait's decision steps and its match check), `AfterDecision` (what the run does next: `END` or `WAIT_AGAIN`) and `ReviewHandover` |
| `org.parasol.intake.observability` | `IntakeActivity` (the sealed CDI events the intake fires), `DashboardTimerFilter` (histogram buckets for the dashboards' AI and Flow timers), `IntakeMetrics` (observes the events into the `claim.intake.*` meters; tags are small fixed sets, never a claim number, `Message-ID`, address or conversation id), and the tag enums `EmailOutcome`, `MatcherResult`, `ReviewAgreement`, `MailboxLockMode`, `MatchedClaimKind`, `SkippedAttachmentReason` (`ClaimIntakeDispatcher` maps the mailbox's `SkippedAttachment.Reason` to it, so this package never depends on `mailbox`), `FailureStage` and `FailureOutcome`. A leaf, like `model` |
| `org.parasol.intake.workflow.mail` | `IntakeEmailReader` (re-reads a run's email from the processing folder), `ReplySteps`, `FileEmailStep` |
| `org.parasol.intake.dev` | `DevClaimEmailSeeder`: the bean exists only with the build property `parasol.dev-seed.enabled=true` (`%dev`, and the two Ollama Maven profiles' `quarkus-maven-plugin` `systemProperties`, since they run dev as `prod`, so `@IfBuildProfile("dev")` wouldn't match), and it acts in `LaunchMode.DEVELOPMENT` only, mails two sample claims to the claims address at startup (one complete, one with no date or place) so the real intake produces a `Pending Review` and a `Pending Information` claim to look at. Needs the same model as any intake email; GreenMail is in memory, so it re-sends on every start |
| `org.parasol.intake.review` | The reviewer's side of the wait (the decision's own records, `ReviewDecided`, `ReviewDecision`, `ReviewOutcome` and `ReviewedFields`, are in `intake.model`): `ReviewDecisionPublisher` (publishes the CloudEvent the waiting run listens for), `ClaimReviewService` (checks the review is open at the reviewer's version and the reviewed values fit the claim, claims it under the claim's optimistic lock, confirms the run is waiting, then publishes), `ClaimSentimentReassessor` (assesses the claimant's sentiment again for a reviewer) and the package-private `ReviewGuard` (the open-review check both start with), plus its domain exceptions (`ReviewNotOpenException`, `ReviewLockLostException`, `ReviewRunNotFoundException`, `ReviewRunNotWaitingException`, `ReviewedFieldsRejectedException`, `SentimentAssessmentFailedException`) |
| `org.parasol.intake.review.rest` | `ClaimReviewResource` (`GET /api/db/claims/{id}/review`, `POST /api/db/claims/{id}/review-decision`, `POST /api/db/claims/{id}/sentiment`), the `ClaimReviewState` / `ReviewDecisionRequest` (with its nested `Fields`) / `SentimentAssessmentRequest` / `SentimentAssessment` DTOs (the decision's outcome/items/fields pairing enforced by the package-private `@ValidReviewDecision` Bean Validation constraint) and `ReviewExceptionMappings` (Problem Details) |
| `org.parasol.intake.agent` | The root `ClaimsMailboxAgent` (`@SequenceAgent`: classifier → `EmailRouter`, returning a `ClassifiedOutcome` through an `@Output` method), the `@ConditionalAgent` `EmailRouter` and its package-private `EmailRoute` rule (matched claim first, then the label) |
| `org.parasol.intake.agent.extraction` | Everything behind `ClaimExtractionWorkflow` (`@ParallelAgent` over `ClaimSummaryAgent`, `ClaimSentimentAgent` and `IncidentDetailsAgent`): its package-private output guardrails and `IsoValues`, plus `ClaimExtractionRules.findMissingItems`. The summary is the only incident text (what `Claim.summary` stores); `IncidentDetailsAgent` only flags, as `IncidentDetails.incidentDescribed`, whether the correspondence says what happened, and anything but `true` makes `INCIDENT_DESCRIPTION` missing |
| `org.parasol.intake.agent.triage` | `EmailClassifierAgent`, `ClaimFollowUpAgent` and its read-only `ClaimStatusTools`, the non-LLM `UnmatchedEmailAgent`, and `ClaimResolver` (a plain AI service, outside the agent topology) |

Dependencies point one way: `chat` → `notification` → `claim`, and `intake` → `claim`. Inside `intake` the sub-packages form a directed acyclic graph (`IntakeArchTests`): `model` and `observability` are leaves everyone depends on, a step sub-package of `workflow` (`mail`, `outcome`, `policy`, `review`) never depends on `workflow`'s root, and whatever needs `ClaimIntakeFlow` itself lives in that root. New features get their own
domain package with the same kind of layer sub-packages. Test packages mirror main, plus the test-only `org.parasol.ui` for Playwright,
`org.parasol.testing` for the shared test profiles, `org.parasol.testing.mail` for the GreenMail helper, and `org.parasol.architecture` for the
application-wide ArchUnit rules (`DomainBoundaryArchTests`: `ai.scoring`'s published API, the baggage rule, the domain directions, no cycles between top-level
packages, every class in a known domain; main code only); the intake's own package rules are `org.parasol.intake.IntakeArchTests`).

Supporting docs:
- `README.md` — build/run instructions, Ollama profiles, Langfuse integration notes
- `langfuse-evaluation.md` — **the** design document: the three-tier evaluation strategy, Langfuse
  platform/language gaps, and the workarounds implemented here. Read this before touching anything
  under `ai.scoring.langfuse`.
- `docs/*.puml` — four PlantUML diagrams: `claim-chat-flow.puml` (renamed from `application-flow.puml`
  once the email intake made that name ambiguous; the business flow — chat → tool → email),
  `continuous-scoring-architecture.puml` (single-container component view of
  the evaluation layer), `continuous-scoring-sequence.puml` (the tier-2 session-scoring
  sequence) and `claim-intake-flow.puml` (the email intake: mail → watcher → dispatcher →
  `ClaimIntakeFlow`'s steps, with the `ClaimsMailboxAgent` topology nested inside, through to the
  review decision waking a waiting run).
- `docs/design/email-claim-intake.md` — the **accepted and implemented** design for the email claim
  intake ([#216](https://github.com/edeandrea/non-deterministic-no-problem/issues/216)): workflow,
  claim states and agent topology, with three diagrams (`docs/design/claim-intake-*.puml`). It is
  kept in sync with the implementation rather than retired, since it's the shortest accurate
  description of the workflow and the agent topology.
- `docs/email-claim-intake-demo.md` — the demo guide for the email intake: five scenarios (a
  complete claim, a claim missing a field, a follow-up, a policy-number conflict, a not-a-claim
  email), what to show for each (Roundcube, the `claims@` folders, the claims list and review
  panel, Langfuse, the agentic and Flow Dev UIs), and the caveats that bite in a live demo
  (GreenMail's in-memory mail, `IncompatibleClassChangeError` on a live-reloaded `Flow` bean).
- `images/arch.png` — the hand-drawn overview of the business flow, framed as "Code I write" vs
  "Is this code?", embedded at the top of README.md's Architecture section with
  `docs/claim-chat-flow.png` below it as the detailed complement. It is a **source-less raster**
  (no `.excalidraw`/`.drawio` original) that has already been pixel-edited — a white rectangle
  painted over a now-removed "Input Guardrails" box describing a component that does not exist (all
  guardrails here are output-side, bar the one tool input guardrail). Changing it means pixel editing or a full redraw, not
  editing a source file, and this machine has no Pillow, numpy or ImageMagick — the last edit
  needed a hand-rolled Python PNG codec.

## Commands

All Maven commands run from the repository root via the wrapper.

```bash
# Dev mode (OpenAI, default) — see Environment variables for OpenAI, Cohere and Gemini keys
./mvnw quarkus:dev

# Dev mode against a local Ollama
./mvnw -Pollama quarkus:dev

# Dev mode against Ollama via its OpenAI-compatible endpoint
./mvnw -Pollama-openai quarkus:dev

# Unit tests
./mvnw test

# A single test class
./mvnw test -Dtest=PolitenessOutputGuardrailTests

# Full verify (unit + integration tests)
./mvnw verify

# Exercise the drift-detection tests (otherwise skipped — see Testing below).
# Needs real OpenAI and Cohere keys and a reachable Langfuse with populated datasets.
./mvnw verify -Dquarkus.profile=drift -Dquarkus.test.profile=drift -Dtest=DriftDetectionTests

# Build, skipping tests
./mvnw package -DskipTests

# Run the built app outside dev mode
java -Dquarkus.profile=ollama,prod -jar target/quarkus-app/quarkus-run.jar
```

**Every dev-mode run starts the mail stack** from `compose-devservices.yml` (Compose Dev Services):
GreenMail (SMTP/IMAP/REST API on random host ports) and the Roundcube webmail on
http://localhost:8000 (log in as any address, any password; README "Reading the emails" lists the seeded claimants'
mailboxes and how to trigger a status email). That holds under the default, `-Pollama`
and `-Pollama-openai` profiles alike. Dev Services follow the dev *launch mode*, not the config profile,
and the Ollama Maven profiles run `quarkus:dev` as `<ai>,prod`, so `quarkus.compose.devservices.profiles:
webmail` (which enables Roundcube) and `quarkus.mailer.mock: false` / `host: localhost` sit at root level
in `application.yml` rather than in `%dev`. Tests get GreenMail only: `%test` blanks the Compose profile, and
surefire/failsafe also set `quarkus.compose.devservices.profiles=none`, because a test whose config profile doesn't
include `test` (`DriftTestProfile` returns `drift`, `-Dquarkus.test.profile=drift`) would otherwise start Roundcube on
port 8000. **The one exception is the Playwright tests' `UiTestProfile`**, which starts Roundcube for
`RoundcubeClaimIntakeE2ETests`: a `@TestProfile` override wins over the surefire/failsafe system property (verified).
- **Roundcube's host port is `${ROUNDCUBE_PORT}`**, with no default in the file, because Quarkus parses
  `compose-devservices.yml` itself (for its wait strategies) and its port parser splits on `:` and reads any `-` as a port
  range, so `${VAR:-8000}` fails the build (`Error parsing PortBinding`). The value comes from
  `quarkus.compose.devservices.env-variables.ROUNDCUBE_PORT`, which Quarkus passes to the compose CLI: `8000` at root level
  in `application.yml`, `0` (random) in `UiTestProfile`. The `config_map.port.8000` label maps the host port into
  `parasol.mail.roundcube-port`, and a `wait_for.logs` label holds the boot until Apache is up.
- None of this has a counterpart in `src/main/kubernetes/dependencies.yml` (a Service and Route, no host port; its own
  readiness probe), so a port or label change here needs nothing there. Image, environment and plugin files still change
  together.
GreenMail keeps mail in memory, so restarting dev mode (or a test run) empties every mailbox.

### Diagrams

```bash
# Re-render every docs/*.puml and docs/design/*.puml to a sibling PNG (pinned PlantUML, needs graphviz `dot`)
./docs/render-diagrams.sh
```

### Frontend (from `src/main/webui/`)

```bash
npm test        # Jest
npm run build   # production build into dist/
```

Quinoa builds the frontend as part of the Maven build — you rarely need to run npm directly.

The Jest suite also runs inside the Maven build. The Playwright test classes use
`@TestProfile(UiTestProfile.class)`, which carries Quinoa's `EnableAndRunTests` overrides (`quarkus.quinoa.run-tests=true`), so Quinoa runs
`npm test` before building the UI, and a failing Jest test fails the `@QuarkusTest` boot. Jest needs the
`src/main/webui/__mocks__/` stubs for CSS and asset imports, and maps deep
`@patternfly/react-icons/dist/esm/...` imports to the CommonJS `dist/js/...` build. `jest.config.js` doesn't
transform `node_modules`, so Jest can't load the ES-module build. `app.test.tsx` renders the app under jsdom with
no backend, so it stubs `axios.get` with a promise that never settles: no request, and no state update after the render
(outside `act`). The committed snapshot therefore always shows an empty claims table; claim rendering is covered by the
Playwright tests, not Jest. **A test that logs fails:** `jest.setup.ts` (`setupFilesAfterEnv`) records every
`console.error`/`console.warn` and fails the test in `afterEach`, so a green run prints nothing (#269: React `act(...)`
warnings and jsdom XHR errors used to fill the Quinoa output). A log that arrives after its test has finished is charged
to whichever test is running, or missed after the last one. Fix the cause (wrap in `act`, stub the request), don't mute
the console.

### CI

`.github/workflows/simple-build-test.yml` runs `./mvnw -B clean verify` on Java 25 across the
`ollama` and `ollama-openai` profiles. CI has no real OpenAI/Cohere/Gemini credentials, so **any new
test must pass under the Ollama profiles**. It runs on pushes to `main` and on pull requests into `main`. A
long-running feature branch whose PRs should run CI too (as `gh216-email-intake` was for #216) has to be added to the
`pull_request` trigger, and removed again once it merges.

**CI supplies Ollama as a GitHub service container,** `ollama/ollama` on `localhost:11434`, with
`granite4:micro`, `qwen3:4b` and `snowflake-arctic-embed` pulled before the build. Both profiles reach
it: `%ollama-openai` points there explicitly, and `%ollama` falls back to the Ollama extension's
default `base-url` because the workflow passes
`-Dquarkus.langchain4j.ollama.devservices.enabled=false` — **on the `ollama` leg only**, since
`quarkus-langchain4j-ollama` (and so its Dev Service) isn't even on the classpath under `ollama-openai`
([#290](https://github.com/edeandrea/non-deterministic-no-problem/issues/290)). See the
[local verification commands](README.md#running-both-ollama-builds) for the same models and placeholder keys.

Don't re-enable the Dev Service in CI. It recreates its container once per augmentation (once per
test profile in a full `verify`) and shuts the previous one down, so an app whose build-time config captured an
earlier container's ephemeral port boots against a dead address. That was a `Connection refused` at
startup for every `@QuarkusTest` without a Dev-Service-free profile.

## Architecture

### Business application — `org.parasol`

**AI services** (Quarkus LangChain4j `@RegisterAiService`):

- `ClaimService` — the chat bot. `@ChatScoped` (session-scoped conversation), exposed as a chat
  route (`@ChatRoute("chat")` / `@DefaultChatRoute`) over the websocket chat-routes endpoint
  `/_chat/routes` provided by `quarkus-langchain4j-chat-scopes-websocket`. Uses RAG over
  `src/main/resources/policies/policy-info.pdf` (Easy RAG, embeddings reused via
  `easy-rag-embeddings.json`) and a `@ToolBox(NotificationService.class)`. Annotated with
  `@OutputGuardrails(DriftDetectionOutputGuardrail.class)`, which is a no-op unless
  `interaction-mode` is `DRIFT_DETECTION`.
- `GenerateEmailService` — generates a `{subject, body}` `Email` record; four output guardrails.
- `PolitenessService` — AI-backed politeness check used by `PolitenessOutputGuardrail`.

**Output guardrails** on `GenerateEmailService` (all extend `GenerateEmailOutputGuardrail`, itself a
`dev.langchain4j.guardrails.JsonExtractorOutputGuardrail<Email>`):
`EmailContainsRequiredInformationOutputGuardrail`, `EmailStartsAppropriatelyOutputGuardrail`,
`EmailEndsAppropriatelyOutputGuardrail`, `PolitenessOutputGuardrail`.
`GenerateEmailService.EMAIL_ENDING` is a Qute template: the department name and phone come from
`parasol.claims-department.*` through `{config:['…']}` (bracket form; the dotted form fails). The ending guardrail
renders it once, at construction, with the same engine that renders the prompt, and checks against that.

**None of them may report success by rewriting the output** — that was [#228](https://github.com/edeandrea/non-deterministic-no-problem/issues/228).
`JsonExtractorOutputGuardrail.validate` returns `successWith(json, value)` unconditionally, which is a
rewrite, and `OutputGuardrailExecutor.handleFatalResult` refuses any retry or reprompt once something
earlier in the chain has rewritten (`"Retry or reprompt is not allowed after a rewritten output"`). With
four of them chained, only the *first* could ever reprompt. So the base deliberately does **not** use the
inherited `validate`: it exposes `extractEmail(AiMessage)` (parse, no rewrite) and `invalidJson(AiMessage)`,
and each guardrail returns `success()` or `reprompt(...)`. `super.validate(...)` is still inherited and
still rewrites — don't call it. `EmailOutputGuardrailChainTests` is the guard; it drives the real
`OutputGuardrailExecutor`, and every `guardrailSuccess` unit test asserts plain `Result.SUCCESS` rather
than `SUCCESS_WITH_RESULT`.

Nothing here needs the rewrite: Quarkus and LangChain4j **already** extract JSON from surrounding prose on
the AI service return path (`PojoOutputParser` → `JsonParsingUtils.extractAndParseJson`, plus
`QuarkusJsonCodecFactory`'s own first-`{`-to-last-`}` regex). What `JsonExtractorOutputGuardrail` still
buys here is its deliberately strict plain `ObjectMapper` and a reprompt — rather than an escaping
`OutputParsingException` — when the output can't be parsed.

The project has **nine output guardrail classes** — the four email ones above, plus `DriftDetectionOutputGuardrail`,
`SessionSentimentGuardrail` and `EvaluatorResultOutputGuardrail`, plus the intake's own two
(`IncidentDetailsOutputGuardrail` and `MaxLengthOutputGuardrail`, in `org.parasol.intake.agent.extraction`), over the
`GenerateEmailOutputGuardrail` base the email four share. There are **zero (LLM) input guardrails**; the one *tool* input
guardrail is below.

**The chat bot can't act on a claim still in intake,** enforced twice. `IntakeCompleteToolInputGuardrail`
(`@ToolInputGuardrails` on `updateClaimStatus`, quarkus-langchain4j's tool input guardrail) reads `claimId` from the tool call's
JSON arguments and refuses before the tool runs, returning the reason to the model. It fails closed: a call whose `claimId` is missing or unreadable is refused too, while an
unknown claim goes through (the tool answers "no claim found"). It is a separate read, so `updateClaimStatus` repeats the check as the authoritative one,
`IntakeClaimStatus.isIntakeOpen` inside the same transaction that would change the status: for a `Pending Review` or `Pending Information` claim it changes nothing,
sends no email and tells the model why (`NotificationService.INTAKE_NOT_COMPLETE`). `IntakeClaimStatus` lives in
`org.parasol.claim.model` rather than `intake` so `notification` doesn't depend on `intake`. The UI's `StatusLabel` shows the
same reason as a tooltip on those two statuses (list and detail page).

**Email flow:** the chat bot calls the `NotificationService.updateClaimStatus` tool → updates the
`Claim` Panache entity → `GenerateEmailService` produces the email → sent via Quarkus Mailer
(GreenMail from `compose-devservices.yml` in dev/test; readable in Roundcube in dev mode). On OpenShift both run
from `src/main/kubernetes/dependencies.yml` (see OpenShift deployment).

**REST:** the REST layer never serializes entities (`RestAndPersistenceArchTests.ENDPOINTS_NEVER_EXPOSE_AN_ENTITY`). Resources hold no queries; they call the Active Record methods
and map to DTO records with `ClaimMapper`.
- `ClaimResource`: `GET /api/db/claims`, `GET /api/db/claims/{id}` return `ClaimDetails`. A missing claim is a
  Problem Details `404` (the resource throws `ClaimNotFoundException` when `findByIdOptional` is empty); before #214 it
  was an empty `204`.
  The UI's claim detail page shows "Claim not found" for it (`ClaimImagesPageTests.unknownClaimSaysTheClaimDoesNotExist`).
- `ClaimImageResource`: `GET /api/db/claims/{id}/images` (`ClaimImageMetadata` list, oldest first) and
  `GET /api/db/claims/{id}/images/{imageId}` (the bytes, with the stored content type and
  `X-Content-Type-Options: nosniff`).
- `ClaimCorrespondenceResource`: `GET /api/db/claims/{id}/correspondence` (`CorrespondenceMessage` list in the order the emails
  happened: the customer's and the replies the intake sent, each with the photos it carried; `[]` for a claim with no recorded
  emails, such as a seeded one; `404` Problem Details for an unknown claim). It feeds the Documents tab.
- **The DTOs are the API contract.** `ClaimDetails` lists every field the UI reads, in snake_case
  (`@JsonNaming` on the record; `category` is the label via `ClaimCategory`'s `@JsonValue`; nulls are omitted by the
  global `serialization-inclusion: non-empty`). A new `Claim` column stays out of the API until it's added to
  the DTO; `ClaimResourceTests.jsonFieldNames` pins the exact set of JSON keys. **The intake's bookkeeping isn't on
  `Claim` at all** (see *The intake's state* below), so fetching a claim neither returns nor loads it;
  `ClaimRetrievalHasNoIntakeBookkeepingTests` (in `org.parasol.intake.model`, since it's an invariant about `ClaimIntakeState`) measures that with Hibernate statistics.
- **Errors:** domain exceptions are mapped once, by `ClaimExceptionMappings` (Quarkus `@ServerExceptionMapper`), to RFC
  9457 Problem Details (`application/problem+json`, `type: about:blank`, `instance` = request path), through the shared
  `org.parasol.problem.ProblemDetail` record (`MEDIA_TYPE` constant and `of(status, detail, uriInfo)` factory). RFC 9457
  is a named standard in its own right, not generic REST plumbing, so it gets its own package rather than a domain's or a
  top-level technical-layer bucket (which would violate the domain-first package structure).
  `ClaimNotFoundException` and `ClaimImageNotFoundException` are `404`. An image that exists but belongs to another
  claim is the same `404` as an unknown image.
- **The email intake's review endpoints** (`org.parasol.intake.review.rest.ClaimReviewResource`, task 10): `GET
  /api/db/claims/{id}/review` returns a `ClaimReviewState` (the claim's status, the `ClaimIntakeState` version, whether a
  review is open, its requested items and the full `MissingItem` list for the UI's checklist) — its own read rather than
  widening `ClaimDetails`, since the intake's bookkeeping stays off the claim DTO. `POST
  /api/db/claims/{id}/review-decision` takes a `ReviewDecisionRequest` (`outcome`, `missing_items`, `fields`, `version`),
  claims the review under the claim's optimistic lock (`ClaimReviewService`), confirms the run has reached its wait (`ClaimIntakeState.reviewWaitingRunId`) and is hosted and `WAITING` in this instance, moves `reviewRunId` to `decidingRunId` in that transaction, then publishes the decision after the commit
  and returns `202 Accepted` with no body once the run has taken it — the UI re-fetches the claim itself, since the call returns before the
  workflow has applied the decision. Errors: `404` for
  an unknown claim, `409` for a claim not open for review, already being decided, a run that isn't
  waiting, or a lost optimistic lock (a stale `version`, or a reply that superseded the review first); each maps through
  `ReviewExceptionMappings`, reusing the shared `org.parasol.problem.ProblemDetail`. A Bean Validation failure is a `400`
  whose `detail` names each violation as the request does (snake_case, like the DTOs' `@JsonNaming`, e.g.
  `fields.incident_date must be a date in the past or in the present`): the resource method and its parameter are left
  off the path, and a class-level violation (`@ValidReviewDecision`) is just its message.
  - **The reviewer edits the claim, so nothing is published before every check passes.** `fields` (`description`, which
    is the claim's `summary`, `incident_date`, `incident_time`, `location`, `category`) is the whole form, not a patch:
    `@ValidReviewDecision` requires every `MissingItem` to have a value **or** be in `missing_items`, never both and never
    neither (so `READY` carries every value), `NEEDS_INFORMATION` to ask for at least one item and `READY` for none, and an
    `incident_time` only with an `incident_date`. Field constraints: `incident_date` `@PastOrPresent`, `description` ≤ 5000
    characters (the `summary` column), `location` ≤ 1000, blank text counts as no value, and `version` is a required `Long`
    (a primitive would turn an omitted version into `0`, which a fresh `ClaimIntakeState` can match). All of these are
    `400`, as is a body Jackson can't read (malformed JSON, a bad date, an unknown category): Quarkus REST wraps most of
    those in a bare `WebApplicationException(400)`, so `ClaimReviewResource` carries its own `@ServerExceptionMapper`s
    for them, scoped to its endpoints rather than app-wide. Then, in the claim transaction, the order is: the claim exists
    (`404`), it's `Pending Review` with its review open (`409`), it's at the reviewer's `version` (`409`), and the reviewed
    values fit the claim (`422`: an incident date before the policy's `inceptionDate`). Jakarta REST 4.0's `Status` has no
    422, so `ProblemDetail.of` takes a `StatusType`.
  - **The reviewed values ride in the decision** (`ReviewDecision.fields`, a `ReviewedFields`, JSON-safe through Flow's
    persistence) and `ReviewDecisionSteps` sets them in the same transaction as the status change, after re-checking the
    claim is still `Pending Review` and being decided by that run. A decision that faults before its commit leaves none of
    them set. Asked fields keep their current value until the customer answers.
  - **`POST /api/db/claims/{id}/sentiment`** (`{ "version": … }` → `200 { "sentiment": … }`) runs
    `ClaimSentimentAgent` again over the claim's stored body (the whole correspondence, capped at
    `parasol.intake.limits.max-body-characters`) and stores the result. Only the sentiment changes, the version isn't
    bumped, and the run isn't touched. It checks the open review and the version (`404`/`409`) before the model call, which
    runs outside any transaction, and again under a `PESSIMISTIC_WRITE` lock on the `ClaimIntakeState` row before it
    stores, so a reply or decision that lands during the call wins (`409`, result discarded). A failed or blank answer is
    `502`; the claim keeps its sentiment. This resource depends only on
  `org.parasol.claim.model` (the established `intake → claim` direction) — never on `org.parasol.claim.rest`'s DTOs, so a
  `ClaimDetails` field addition can't silently go stale here the way a hand-rolled copy would. `ProblemDetail` itself
  moved out of `org.parasol.claim.rest` (where it first lived, nested in `ClaimExceptionMappings`) into the neutral
  `org.parasol.problem` once this resource needed it too — it carries no claim-specific fields, so leaving it under one
  domain's package would have been the same kind of accidental coupling, just one step removed.
  - **A decision is published directly after the claiming transaction commits, and republished until the run takes it** (#284):
    `ClaimReviewService.submit` first claims the review (`claimReview`, `REQUIRES_NEW`: the open-review, version and fit checks, then the
    run must be ready **and** hosted here: `isReadyForDecision` is `ClaimIntakeState.isReadyForDecision()` and `activeInstance(runId)` is
    `WAITING` in this instance, else `409` `ReviewRunNotWaitingException`). Then it
    publishes through `ReviewDecisionPublisher` every `parasol.intake.review.publish-interval` (default `250ms`) up to
    `parasol.intake.review.max-publish-attempts` (default `20`) times, until the claim's `decidingRunId` no longer names the run (the decision steps
    clear it on success, and on a fault that puts the claim back in review). That republish-until-taken is what closes F2b (a run's `WAITING`
    status becomes visible a couple of statements before its `listen` registers a consumer): a lost event is simply retried, and a duplicate is
    harmless, since `isForThisRun` checks the run id and the claim's state again. A decision nobody takes puts the review back to open
    (`restoreReview`, only while `decidingRunId` still names the run) and is a `409`, so the reviewer decides again. Flow's publisher is in
    memory, so this only reaches runs in this instance: the reason the intake is single replica (see Gotchas).
  - **Flow is a black box: neither the app nor its tests read or write its tables** (`FlowBoundaryArchTests`, over main *and* test code:
    nothing depends on Flow's JPA layer, `io.quarkiverse.flow.persistence..`, and native SQL or raw JDBC is allowed only in
    `org.parasol.claim..`, which owns its tables; ArchUnit can't read a table name in an SQL string, so that's the proxy). Tests read Flow's
    persisted runs through its public `PersistenceInstanceReader` (`PersistedRuns`, test-only, used by `IntakeScenario`). "Is the run waiting?" is the app's own
    `ClaimIntakeState.reviewWaitingRunId`, set by the `awaitReview` task (`ReviewDecisionSteps.awaitReview`) that sits just before
    `waitReview` on every path into it (first arrival, a resumed review, wait-again after a decision fault). The review is ready
    (`isReadyForDecision`) when it equals `reviewRunId`; a new run id or a cleared `reviewRunId` makes the old value harmless, so
    nothing clears it. After a restart the claim names a run nobody hosts, so a decision is a `409` until `ReviewReclaimer` gives the claim a
    new run. `PersistenceInstanceReader.find` is never used for an intake run, not even in tests: since serverlessworkflow 7.35.4 (quarkus-flow
    1.4.0) it returns a new, unstarted instance whose status is always `PENDING`, and Flow persists a status only for a suspended run
    (never `WAITING`). Before 1.4.0 it returned the live instance when there was one, and left a `PENDING` stand-in in `activeInstances`
    when there wasn't. Only `start()` registers an instance now (open-workflow-specification/sdk-java#1816), so an instance created and never
    started (a lost take-over in `ReviewRecoverer.handOver`, a `start()` that threw in `ClaimIntakeDispatcher.startRun`) leaves nothing behind;
    `IntakeExtensionsTests.anInstanceThatIsNeverStartedIsNotActive` pins that.

**The `Claim` entity** (`org.parasol.claim.model`, table `claims`; serialized only through `ClaimDetails`):
- **`id`** is the Panache numeric primary key (`claims_seq`). REST paths, UI routes, `ClaimBotQuery.claimId`
  and the `NotificationService` tool all use it.
- **`claimNumber`** is a separate `@NaturalId` (`CLM` + 8 digits, unique, not updatable). PostgreSQL
  generates it on insert:
  - **The column default** is `@ColumnDefault(ClaimNumberGenerator.COLUMN_DEFAULT)`, which is
    `'CLM' || lpad(nextval('claim_number_seq')::text, 8, '0')`.
  - **`@ClaimNumber`** is a `@ValueGenerationType` meta-annotation for `ClaimNumberGenerator`, which is an
    `OnExecutionGenerator` + `ExportableProducer`. It leaves the column out of the `INSERT`, reads the value
    back with `insert … returning claim_number`, and registers `claim_number_seq` (`start with 1000000
    increment by 1009 maxvalue 99999999`) with Hibernate's schema management.
  - **The first numbers** are `CLM01000000`, `CLM01001009`, `CLM01002018`, …; capacity is about 98,000 claims.
  - **Lookup:** `Claim.findByClaimNumber(String)` returns `Optional<Claim>` via `session.find(..., KeyType.NATURAL)`.
- **`category`** is a `ClaimCategory` enum (`SINGLE_VEHICLE`, `MULTIPLE_VEHICLE`, `THEFT`, `OTHER`).
  - **Database:** stored as the constant name (`@Enumerated(STRING)`, so Hibernate adds a CHECK constraint).
  - **JSON:** written as the display label ("Single vehicle", …, "Other") via `@JsonValue`.
  - **Input:** `ClaimCategory.fromValue` (`@JsonCreator`) accepts a label or a constant name, ignoring case,
    and throws `UnknownClaimCategoryException` otherwise.
- **`incidentDate`** (`LocalDate`) and **`incidentTime`** (`LocalTime`, nullable) replaced the old free-text
  `time` / `claim_time`. `ZonedDateTime` was rejected because claim emails rarely state a time zone.
  The UI formats them with `src/main/webui/src/app/utils/formatIncident.ts`, whose `toLocalIsoDate` also gives the
  review form's latest selectable date in the user's time zone (`toISOString()` is UTC, already tomorrow in the evening
  west of it, which the backend's `@PastOrPresent` would reject).
- **Sizes:** `subject`, `body` and `location` are unbounded `text` (`Length.LONG32`; not `@Lob`, which
  maps to `oid` on PostgreSQL). `summary` and `sentiment` stay `length = 5000`. `status` is free text.

**Schema and seed data:** Flyway owns the schema (see *Database migrations* under Configuration profiles).
`src/main/resources/db/migration/V2__seed_claims.sql` seeds six claims (ids 1–6) and ends with
`ALTER SEQUENCE claims_seq RESTART WITH 7`.
- **It omits `claim_number`,** so the column default numbers the rows in insert order (`CLM01000000` … `CLM01005045`).
- **It uses the enum constant names** for `category`.
- It runs once per database, as a migration; the test suite cleans the database at every boot, so tests start from it.
- `ClaimImageSeeder` attaches the 12 JPEGs in `src/main/resources/seed/claim-images/` to the six sample claims,
  matched by their explicit ids (1–6), not their generated claim numbers. See Gotchas.

**The intake's state** (`ClaimIntakeState`, package `org.parasol.intake.model`, table `claim_intake_state`): the plumbing the email
intake keeps about a claim it created or updated. It is **not part of the claim domain**: `Claim` has no reference to it
and no intake columns (not even a version), so no claim fetch can load it, and `ClaimMapper`/`ClaimDetails` never see it.
- **Shape:** a unidirectional `@OneToOne(fetch = LAZY) @MapsId` from the state to the claim, so the row shares the claim's
  id and goes with it (`@OnDelete(CASCADE)`). A seeded claim has no row until the intake first touches it. Use
  `ClaimIntakeState.findForClaim` (empty if none), `forClaim` (find or create) and `createFor(claim, conversationId)`
  (the conversation id is `updatable = false`, so it must be set before the insert).
- **Contents:** `reviewOpenedAt` (when the claim went into `Pending Review`; read by the review-wait timer and the `review.oldest.pending` gauge), `reviewRunId` (the run waiting for the review), `decidingRunId` (task 10 moves it there when it claims the
  review), `intakeConversationId`, `policyNumberGenerated`, `requestedItems` (what the customer was asked for; table
  `claim_requested_items`, stored as constant names) and the `@Version`.
- **The lock is on this row.** A reply that supersedes a review and a reviewer's decision both write it, so the race is
  serialized there. Someone editing a claim's own details is a different concern and would need its own lock on `Claim`.
- **`ClaimCorrespondence`** (`org.parasol.claim.model`) records every inbound email the intake accepts, and every reply it sends
  about a claim: unique `Message-ID` (the duplicate check is insert-and-catch), a nullable claim set once an inbound email creates or
  matches one, direction (`INBOUND`, or `OUTBOUND` for a reply: `recordReply` persists one), sent date, `receivedAt` (the mailbox's IMAP
  INTERNALDATE, which a sender can't set; non-null), sender, the nullable subject, `createdClaim` (true only for the email that created its claim; the UI shows the claim's own content first unless one does, so a claim entered by hand keeps it) and the stripped text. For an outbound row `sentDate`
  and `receivedAt` are both when the mail server accepted the reply (by the app's clock), the subject is as sent (with its `[CLM…] Re:` prefix) and the text
  is what was sent. `listForClaim(Claim)` (and `listForClaim(long)`, which throws `ClaimNotFoundException`) orders by id, the order the rows were
  recorded: an inbound row's `receivedAt` is the mail server's clock and an outbound one's the app's (separate pods on OpenShift), so the times can't order
  the two sides. `ClaimCorrespondenceResource` looks the claim up once and lists both the emails and the images by it. `countInboundForClaim` and
  `findFirstInboundReceivedAt` filter on `INBOUND`, so the claim metrics ignore replies. Reply headers are matched against it
  (`findClaimByMessageIds`), so a customer reply that names only our reply's `Message-ID` still finds the claim. The chat bot's
  `NotificationService` emails aren't recorded.

**Claim images** (`ClaimImage`, table `claim_images`):
- **Persistence is Active Record, like `Claim`:** `listForClaim(claimId)` (throws `ClaimNotFoundException`),
  `findForClaim(claimId, imageId)` (returns `Optional`; always matches claim **and** image id, so another claim's
  image is empty; `ClaimImageResource` throws `ClaimImageNotFoundException` for the 404),
  `hasImage(claim, kind, fileName)` and `store(claim, kind, fileName, contentType, data)`. #216's intake stores
  attachments through `store`. Image ids are table-wide `PanacheEntity` ids.
- **`correspondence`** is a nullable link to the `ClaimCorrespondence` row of the email that carried the image (`@OnDelete(SET_NULL)`,
  so deleting the email keeps the image). The intake stores through `store(correspondence, …)`, which takes the claim from the row;
  seeded images have none, and `ClaimMapper.toMessages` puts only linked images into a message.
- **`kind`** is `ORIGINAL` (customer photo) or `PROCESSED` (annotated damage image). New claims never get processed
  images.
- **`contentType` is an allow-list,** the `ClaimImageContentType` enum (JPEG, PNG, GIF, WebP; stored as the constant name,
  JSON and `Content-Type` use the media type). Resolve an outside media type with `ClaimImageContentType.find` /
  `fromMediaType` (accepts aliases like `image/jpg` and ignores parameters). Never widen it to `image/*`: the endpoint
  serves the bytes back on the app's own origin, so `image/svg+xml` or `text/html` would be stored XSS.
- **`data`** is `byte[]` with `@Column(length = Length.LONG32)`, which is `bytea` on PostgreSQL (`@Lob` would be an
  `oid` large object; `ClaimImageTests` checks the column type). It's `@Basic(fetch = LAZY)` (Hibernate bytecode
  enhancement), so listing images never reads the bytes.
- **Validation:** `@NotNull` / `@NotBlank` / `@NotEmpty` fail the flush with a `ConstraintViolationException` (empty
  data, blank file name).
- **The `claim_id` foreign key is `on delete cascade`** (`@OnDelete`) and indexed, so deleting a claim deletes its
  images; tests only need `Claim.deleteById`.
- **Image URLs are root-relative** (`/api/db/claims/{id}/images/{imageId}`), built by `ClaimMapper` from the
  resource's `@Path`s. `%openshift` terminates TLS at the route and doesn't enable proxy forwarding, so a URL built
  from the request would come out as `http://`. The UI resolves it against `backend_api_url`'s origin.
- **`ClaimMapper`** is MapStruct (`mapstruct-processor` on the compiler's `annotationProcessorPaths`) with the
  `JAKARTA_CDI` component model, one mapper for the claim aggregate (`Claim` → `ClaimDetails`, `ClaimImage` →
  `ClaimImageMetadata`). `unmappedTargetPolicy = ERROR` fails the build if a DTO field has no source; unmapped entity
  fields are ignored on purpose. The image mapping only reads metadata fields, so it never triggers the lazy `data`
  load.

**Frontend:** React + TypeScript + PatternFly in `src/main/webui/src/app/`, SPA routing enabled.

### AI quality layer — `ai.scoring`

Configuration is driven by `ScoringConfig` (`aiscoring.*`) and `LangfuseConfig`
(`aiscoring.langfuse.*`), both `@ConfigMapping` interfaces.

`InteractionMode` (default `NORMAL`) selects whether tier 3 is armed:

- `NORMAL` — `DriftDetectionOutputGuardrail.validate` returns `success()` immediately.
- `DRIFT_DETECTION` — the guardrail actually evaluates and can fail the response.

Tiers 1 and 2 are independent of this switch; they are controlled by the
`aiscoring.langfuse.evaluation.*` flags instead.

The three evaluation tiers (see `langfuse-evaluation.md` for the full rationale):

1. **Per-trace** — native Langfuse LLM-as-a-Judge. `LangfuseEvaluationInitializer` programmatically
   creates the Langfuse model, LLM connection, score config, evaluator, and evaluation rule on a
   `StartupEvent`, gated on `initialize-on-startup`. It uses the `LangfuseOperations` layer
   (`createIfAbsent` / `upsert` / `findByName`) from Quarkus AI Telemetry's Langfuse extension, dropping to the raw
   `langfuse.api()` client only for the evaluator update call, which the operations layer does not
   cover. `createEvaluationRule` installs two `NONE_OF` filters on the rule: `environment` not in
   (`langfuse-llm-as-a-judge`, `llm-as-judge`) — which is what stops the judge from scoring its own
   output — and `type` not in (`SPAN`, `EVENT`), so only generations get scored.
2. **Session-level** — Langfuse has no session evaluation target, so this is custom code.
   `ConversationalBaggageHandler` (the chat adapter, `ai.scoring.conversation.chat`) observes
   `ChatScopeStarted/Activated/Deactivated/Ended`, makes the scope id the current conversation through
   `ConversationContext` (OTel baggage, `gen_ai.conversation.id`), and on session end fires a
   `ConversationEndedEvent` through `ConversationEvents.ended` (`fireAsync`; a failed observer is logged there).
   `ConversationEndedScorer` (`ai.scoring.evaluation`) is the one `@ObservesAsync` observer: it calls
   `SessionScoringService.scoreSession` on the async-observer worker thread, so the handler doesn't know scoring
   exists. Only the chat fires the event today.
   `LangfuseSessionScoringService` polls Langfuse until the session's observations are ingested
   (OTel flush + async ClickHouse ingest), reconstructs `ConversationExchange`s, asks
   `SessionSentimentService` for a `SessionSentiment` (that AI service carries
   `@OutputGuardrails(SessionSentimentGuardrail.class)` — an `@ApplicationScoped`
   `JsonExtractorOutputGuardrail<SessionSentiment>` in `ai.scoring.langfuse.session` that exists
   purely as deserialization insurance for models that wrap their JSON in prose), and posts the
   score back with
   `langfuse.scores().create(...)` — deliberately the synchronous tree, because the score must land
   before `scoreSession` ends the enclosing `ComputeSessionScore` span. The observation query is a
   typed `ObservationFilter` (`sessionId` + `fields("core,basic,io,metadata")`) handed to
   `async().observations().matching(filter).findAll()`; `findAll()` pages through *all* matching
   observations, so a session is no longer capped at one page. That call is wrapped in
   `Uni.createFrom().deferred(...)`, which is load-bearing rather than stylistic: it is the retried
   step of the polling pipeline and must re-query on every re-subscription, otherwise each retry
   replays the first (empty) response and the session silently goes unscored. It also records the
   exchanges as a Langfuse dataset, gated on `create-dataset-on-session-close`: dataset names are
   deduplicated and created sequentially through `async().datasets().createIfAbsent(...)` (not
   atomic, so concurrent creation of the same name would race it against itself), then the dataset
   items are created in parallel through `async().datasetItems().create(...)`.
3. **Drift detection** — `DriftDetectionOutputGuardrail` runs the quarkus-langchain4j evaluation
   framework (`Evaluation.withSamples(<datasetName>)`) and returns a `fatal` result carrying a
   `DriftDetectionException` when the score falls below `aiscoring.threshold`.
   `DriftDetectionChatRouteExceptionHandler` turns that into a `DRIFT DETECTED!!!` chat-route error
   instead of a stack trace.

   Two pieces plug into that framework:
   - `LangfuseDatasetSampleLoader` (`SampleLoader<String>`) supplies the samples. It is **not**
     called directly — it is discovered via `ServiceLoader` through
     `src/main/resources/META-INF/services/io.quarkiverse.langchain4j.testing.evaluation.SampleLoader`,
     grabs `LangfuseOperations` via `CDI.current()`, checks the dataset exists with
     `datasets().findByName(...)` in `supports`, and reads the items with
     `datasetItems().matching(DatasetItemFilter...).streamAll()` — no hand-written page arithmetic.
     Two non-obvious constraints: `DatasetItemFilter` has no status criterion, so the
     `DatasetStatus.ACTIVE` filter necessarily stays client-side; and `streamAll()` is lazy, so the
     terminal `.toList()` has to run *inside* the `try` or the `LangfuseNotFoundException`-to-empty-list
     behavior silently stops working.
   - `Evaluator` (`EvaluationStrategy<String>`) scores them by delegating to the `EvaluatorAgent`
     AI service (the `judge` model), whose `isResponseCorrect` method carries
     `@OutputGuardrails(EvaluatorResultOutputGuardrail.class)` — an `@ApplicationScoped`
     `JsonExtractorOutputGuardrail<EvaluatorResult>` in `ai.scoring.langfuse.evaluation`, again just
     deserialization insurance rather than business validation. `Evaluator` is the only
     `EvaluationStrategy` bean in the project —
     despite `quarkus-langchain4j-testing-evaluation-semantic-similarity` being on the classpath,
     nothing currently wires up a semantic-similarity strategy.

**Dataset naming — the critical invariant.** The dataset name is the LangChain4j AI service span
name verbatim: `langchain4j.aiservices.<AiServiceClassName>.<methodName>`.

- **Write side:** `AiServiceDatasetSpanProcessor` (an OTel `SpanProcessor`) stamps
  `langfuse.dataset.name`, `ai.service.class`, and `ai.service.method` onto the AI service root span
  and cascades them to every descendant (tool executions, model generations).
- **Read side (tier 2):** `ConversationExchange` resolves the name with a five-step fallback —
  attributes on the observation → attributes on an ancestor → name of the nearest
  `langchain4j.aiservices.*` ancestor → trace name → the observation's own name. It also probes
  three different metadata shapes (`langfuse.dataset.name`, `attributes.langfuse.dataset.name`, and
  a nested `attributes` map) because Langfuse's OTLP ingestion has changed shape across releases.
- **Read side (tier 3):** `DriftDetectionOutputGuardrail` rebuilds the name from the LangChain4j
  `InvocationContext` (simple interface name + method name).

All sides share `AiServiceAttributes.AI_SERVICES_PREFIX` — **if you change the naming on one side,
change it on the others or drift detection silently finds no samples** (it returns `success` on
`SampleLoadException`, so a broken name looks like a pass, not a failure).

### Conversation core — `ai.scoring.conversation`

Which work belongs to which conversation, and what happens when one ends. Generic and framework-neutral, ready to
be extracted: the core depends only on the OTel API/SDK, CDI and JBoss Logging. Frameworks feed it through adapters in sub-packages; consumers observe its
events and never call an adapter. The intake's only link to it is an instance metadata key on its Flow runs (below): no intake class
imports `ai.scoring`.

- **Core:** `ConversationContext` (`currentId`, `enter`, `callIn`; the id is OTel baggage under
  `CONVERSATION_ID_KEY` = `gen_ai.conversation.id`), `ConversationIdSpanProcessor` (copies the parent context's baggage entry
  onto every span at `onStart` so Tempo and tests see the same ID even with Langfuse export off),
  `ConversationEndedEvent` and `ConversationEvents` (`fireAsync`, logging any
  observer failure).
- **Adapters:** `chat` (`ConversationalBaggageHandler`, chat scopes) and `flow` (below). The agentic sub-workflows need none.
- Quarkus 4 restores the previous OpenTelemetry context when a propagated task ends. `OtelContextLeakGuardTests` covers both pool threads and inline execution.
- **The `flow` adapter gives a Flow run its conversation id; the intake has no `ai.scoring` or OTel baggage code** (#232, task 02).
  - **The contract is instance metadata:** a run belongs to a conversation when its instance carries the id under
    `gen_ai.conversation.id`, set between `instance(…)` and `start()`. `ClaimIntakeFlow.newRun(IntakeRun)` is the one place the intake
    does that (the key is the intake's own constant, since it can't import `ai.scoring`'s), and both start paths
    (`ClaimIntakeDispatcher.startRun`, `ReviewRecoverer.handOver`) create their run through it. **A run created with `instance(…)`
    directly silently has no id on its spans** (`IntakeArchTests.EVERY_INTAKE_RUN_IS_CREATED_BY_NEW_RUN` fails the build: no intake class but `ClaimIntakeFlow` may call `instance`/`startInstance` on a `Flow` or `WorkflowDefinition`; `activeInstance` lookups are fine). `IntakeRun.conversationId` stays the run's own data; the adapter doesn't read the input.
  - **Three parts, public SPIs only** (documented on `FlowConversationListener`): the listener (an `@ApplicationScoped`
    `WorkflowExecutionListener`, priority 0, so it runs before Flow's OTel listener at the default 1000) records instance id →
    conversation id in `onWorkflowStarted` and forgets it on completed, failed and canceled; `FlowConversationSpanProcessor` stamps
    Flow's own spans (`workflow.create`, `workflow.execute`, `task.execute`) by their `flow.workflow.instance.id`;
    `FlowConversationTaskProxy` (a `CallableTaskProxyBuilder`, loaded by `ServiceLoader` from `META-INF/services`, not a bean) puts
    the id in baggage around each call task's body, so the AI, JDBC and mail spans and the agentic sub-workflows started inside a step
    carry it. **Both halves are needed:** without the proxy the spans inside a step lose the id, without the processor Flow's own do.
  - **The proxy's priority (50) must stay below `OTelTaskSpanProxy`'s 100** (package-private in quarkus-flow-opentelemetry): the lower
    priority is the inner proxy, and above 100 the OTel proxy's context would replace the baggage.
    `FlowConversationAdapterTests.flowLoadsTheTaskProxyInsideItsOwnOpenTelemetryProxy` compares the two as Flow loaded them.
  - A run without the metadata (any other workflow, the generated agentic ones) is left alone. Spans started outside a task body and
    without Flow's instance attribute (what a listener does after a run faults) get no id, as before.
  - `IntakeSpanPropagationTests` (two and eight concurrent runs, a woken review run, a replacement run), `IntakeTracingTests` and
    `IntakeLangfuseDeliveryTests` are the guards on the intake side, `FlowConversationAdapterTests` on the adapter's, with a workflow of
    its own.
- **What else the intake's observability adds** (task 11 of #216):
  - The LangChain4j 1.25.0 BOM in `pom.xml` restores Flow execution for declarative agents. LangChain4j 1.24 bypasses the registered `WorkflowAgentsBuilder`, so the agents return results without creating the nested workflows or their spans (langchain4j/langchain4j#7421).
  - **Flow types its own agent spans since quarkus-flow 1.4.0** (quarkiverse/quarkus-flow#1122, which replaced this app's reflective `FlowSpanTypingProcessor`): the `workflow.execute` span of a generated agentic workflow is `gen_ai.operation.name=invoke_agent` with `gen_ai.agent.name` from the composite annotation's `name` (falling back to the method name), and the run's own `claim-intake` workflow isn't typed. **The three composite agents' names** (`claims-mailbox-agent`, `claim-extraction-workflow`, `email-router`) are what the agent names were before 1.4.0 and match `flow.workflow.name`; `IntakeSpanPropagationTests` pins that. Flow also types, at runtime (#1141, `quarkus.flow.otel.genai.detect-agent-calls`, on by default), the `task.execute` span of a generated workflow's task that runs a leaf agent (`classifyEmail-0`, …; task names are the `@Agent` method names) as that agent. **Every intake agent, composite and leaf, sets its annotation's `name` to the kebab-case of its class** (`email-classifier-agent`, `claim-summary-agent`, …), so `gen_ai.agent.name` follows one rule; `IntakeArchTests.EVERY_INTAKE_AGENT_IS_NAMED_AFTER_ITS_CLASS` enforces it, and the name changes no task, span or dataset name. The Langfuse-specific part is `ai.scoring.langfuse.otel.LangfuseFlowSpanTypingProcessor`: every `task.execute` (a step, usually plain Java) is a `chain` (`langfuse.observation.type` only; quarkus-langfuse 0.9.1 retains it under `AI_ONLY` without a synthetic GenAI operation name). A leaf-agent task therefore carries both, and **Langfuse shows it as a `CHAIN`**, since the explicit `langfuse.observation.type` wins (`IntakeLangfuseDeliveryTests`); the stamp is made at `onStart`, before Flow's runtime typing, and deciding later would need the SDK's `internal` `ExtendedSpanProcessor.onEnding`.
  - `@MailClientSpan` (an interceptor binding in `org.parasol.intake.observability`, handled by the package-private `MailClientSpanInterceptor`; a parameter marked
    `@SpanAttribute` becomes a span attribute, as the folder does) wraps `ClaimsMailbox`'s IMAP operations (`imap list|find|move|moveOldest|moveWithoutMessageId`) and `IntakeReplySender`'s `deliver`
    (`smtp send`, the one place the four public send methods hand their send to, so recording the reply isn't inside the span or `claim.intake.mail.client.duration`) in `CLIENT` spans with `messaging.system`, `server.address`, `server.port` and the folder, plus, on a send, `claim.intake.reply.template` (a fixed set, set by `IntakeSpanAttributes` from `ReplySent`, so the sender has no tracing code), never an address or `Message-ID` (a failure
    records only the exception type). `IntakeReplySender` wraps the OTel `Context` onto its virtual thread so the send stays in the run's trace. Only a call through the CDI proxy is
    intercepted (a private method isn't); `unprocessed()` → `list(...)` is, since Quarkus intercepts self-invocation of non-private methods. The metrics are CDI events, not
    calls: a step injects `IntakeActivities` and publishes a fact, which logs and swallows an observer's failure so telemetry never changes what the intake does (it fires the CDI `Event<IntakeActivity>` synchronously, since the status and decision observers are transactional and the reply observer needs the send's span current) (`EmailHandled`, `EmailAccepted`, `EmailMatched`, `EmailClassified`, `NewClaimExtracted`, `ClaimStatusChanged`, `ReplySent`, `ReviewDecisionApplied`, `ClaimCompleted`, `IntakeFailed`,
    `MailClientCompleted`, `MailboxLockAcquired`, `InboxDepthMeasured`, `WatcherConnectionChanged`, `WatcherReconnecting`); `IntakeMetrics` (`@Startup`, so its gauges exist from boot) observes them. The status and decision
    observers are `AFTER_SUCCESS`, so a rolled-back change isn't counted; the rest observe at once. A class a test builds by hand takes
    `IntakeActivityEvents.into(registry)` (test; it builds the package-private `IntakeMetrics` over that `MeterRegistry`) for its `IntakeActivities`. An annotation couldn't carry the tags, which the code computes (an outcome, a template, a status).
  - Log lines from a step carry `traceId`/`spanId` in the MDC (Quarkus does that). Flow's own lifecycle logs don't (quarkus-flow#1013).
  - Flow's persistence emits about 58 root traces per run. They are kept and unsampled.
  - **`ClaimsMailboxAgent` extends `MonitoredAgent`** so the agentic Dev UI can show each execution.
    The monitor captures correspondence in agent inputs. Before the inbox watcher starts, `AgentMonitorConfigurer`
    sets `maxRetainedSessions` to zero outside `LaunchMode.DEVELOPMENT`. Check launch mode because both Ollama
    dev commands activate the `prod` profile. Dev mode keeps the library default (100 session IDs each for
    successful and failed executions in 1.25.0-beta35). The agent call ends before Flow waits for review.
    `AgentMonitorConfigurerTests` checks that the monitor is empty at that point in test mode.
    On upgrades, run `ClaimExtractionWorkflowTests`, `AgentMonitorConfigurerTests` and `IntakeSpanPropagationTests`
    together across independent boots. Check the logs for listener errors even when all tests pass.
    See the [restoration checks](.tasks/gh326-quarkus4-follow-ups/PLAN.md#agent-monitor-restoration).
  - `%test` disables the Langfuse span processor at build time with `quarkus.ai-telemetry.langfuse.otel.enabled=false`.
    `org.parasol.testing.LangfuseExportTestProfile` re-enables it.
  - Metrics: `claim.intake.emails{outcome}`, `.claim.status.transitions{status}`, `.replies{template}`, `.review.decisions{decision}`, the `.review.wait` timer,
    `.failures{stage,exception,outcome}` (`outcome` is `fatal` for a run that faulted with nothing picking its claim up, `recovered` when something did: a decision that couldn't be applied (the claim goes back in review) or whose email couldn't be sent (`ReviewDecisionSteps` fires these, since neither reaches `IntakeFailureHandler`), or a faulted run whose review `ReviewRecoverer` handed to a new run (`IntakeFailureListener` passes that outcome to `IntakeFailureHandler.handle`). So a rising `fatal` means claims are faulting with nothing left handling them; `stage` is `fetch`, `move`, `agent`, `persist`, `reply` or `unknown`: the mailbox throws `MailboxMoveException` for a change and the reply sender wraps every send failure or timeout in `ReplyFailedException`, so the stage names the operation, not the library underneath), gauges `.reviews.pending` (a DB count) and `.watcher.connected`, counter `.watcher.reconnects`.
    `.emails` counts what finally became of an email, exactly once: `FileEmailStep` fires `EmailHandled` as the email is filed (every reply path ends there; a run that
    hands the email back to the queue for a decision doesn't, so its rerun counts it), the dispatcher counts `skipped_auto_reply` and `duplicate`, and the failure handler `failed`
    — but **only for an email still in the processing folder**. One that has left it was counted, and answered, when it was filed, so a run that faults after that counts no
    second email (and sends no second reply): see *Where the email is decides what its sender hears* below.
    In tests the composite registry's first child is the OTel bridge, which records nothing, so tests inject `SimpleMeterRegistry` (`TestMeterRegistry`).
  - **More metrics (task 11b, [#271](https://github.com/edeandrea/non-deterministic-no-problem/issues/271)):** `claim.intake.email.latency{outcome}` (timer; from the IMAP received date, carried on `IntakeRun.receivedAt` → `IntakeState.receivedAt` to `FileEmailStep`;
    the dispatcher's skips and duplicates and the failure handler record it too, but the failure handler only for an email still in the processing folder, since one already filed was counted when it was
    filed and the time since it was received would include its whole review wait), `.email.size` (bytes), `.attachments{result=kept|skipped, reason}`, `.classifications{email_type, matched_claim=none|pending|other}`
    and `.matcher.result{result}` (`MatcherResult`) (both **per evaluation**: a requeued email is classified and matched again, while `emails` still counts it once), `.extraction.completeness` and `.missing.items{item}`
    (new claims only, from `NewClaimExtracted`), `.claim.emails` (the claim's inbound correspondence when a reviewer marks it ready) and `.claim.time.to.complete` (first inbound email's received time to `In Process`;
    both from `ClaimCompleted`), `.review.overrides{agreement}` (`agreed` is `READY` with no field changed, per `ReviewedFields.changes`, computed before `applyTo`; `NEEDS_INFORMATION` is always `overridden`),
    `.mail.client.duration{protocol, operation, outcome}` (from `MailClientSpanInterceptor`, which times every `@MailClientSpan` call) and `.mailbox.lock.wait{mode}` (from `ClaimsMailbox`).
    Two gauges: `.inbox.depth` (set by `InboxDepthMonitor` every `parasol.intake.metrics.inbox-depth-interval`, default 30 s, because a gauge that read IMAP would log in on every scrape and wait behind a move; `NaN` until the first
    measurement) and `.review.oldest.pending` (seconds, from `ClaimIntakeState.oldestPendingReviewOpenedAt`; `0` when no review is pending). `ApplyOutcomeStep` and `ReviewDecisionSteps` publish their status, extraction,
    decision and completion activities **inside** their transaction, observed `AFTER_SUCCESS`, so a rollback counts nothing. Not built, on purpose: token usage per run (Langfuse and quarkus-langchain4j already have it), a
    separate AI-reply counter (`replies{template=status_answer}`) and loop-guard skips (`emails{outcome=skipped_auto_reply}`).
- **Layering is enforced** by `ConversationLayeringArchTests` (ArchUnit, main classes only): the core references no adapter,
  no other `ai.scoring` package, no framework and nothing in `org.parasol`, and adapters never reference each other.
  `ai.scoring.ScoringBoundaryArchTests` holds the wider rule: nothing in `ai.scoring` depends on `org.parasol`. ArchUnit sees
  class references in signatures, bodies and annotations, not a class named only in a string constant or in Javadoc.

### Models

Model names are configured in `src/main/resources/application.yml` and resolve per profile:

| Model name | Used by | Default (OpenAI profile) |
|---|---|---|
| `parasol-chat` | `ClaimService` | `gpt-6-luna` |
| `generate-email` | `GenerateEmailService` | `gpt-6-luna` |
| `politeness` | `PolitenessService` | `gpt-6-luna` |
| `session-sentiment` | `SessionSentimentService` | Cohere `command-r7b-12-2024` via its OpenAI-compatible endpoint |
| `judge` | `EvaluatorAgent` (drift detection) | Cohere `command-r7b-12-2024` via its OpenAI-compatible endpoint |
| `claim-intake` | `EmailClassifierAgent`, `ClaimFollowUpAgent`, `ClaimSummaryAgent`, `ClaimSentimentAgent`, `IncidentDetailsAgent` and `ClaimResolver` | `gpt-6-luna` |

Note the Cohere models are reached through the **OpenAI** extension pointed at
`https://api.cohere.ai/compatibility/v1` with `COHERE_API_KEY` — there is no Cohere-specific
extension in the build.

Since quarkus-langchain4j 1.14 the OpenAI extension leaves `temperature` and `top-p` out of the request
unless they are configured, so the provider's own default applies. The four `gpt-6-luna` blocks
(`parasol-chat`, `generate-email`, `politeness`, `claim-intake`) deliberately set neither: `gpt-6-luna`
is a reasoning model (default effort `medium`) and OpenAI rejects both parameters with
`Unsupported parameter: 'top_p' is not supported with this model` unless `reasoning.effort` is `none`.
Don't add them back. The Cohere blocks (`session-sentiment`, `judge`) keep explicit values to preserve the
pre-1.14 wire behavior (temperature `1.0` unless overridden, top-p `1.0`). The `%ollama-openai` profile
sets `temperature: 1` and `top-p: 1` itself for the same reason, since Ollama has no such restriction.

There are **two separate judges**, which is easy to confuse:
- The in-app `judge` model above, driving `EvaluatorAgent` → `Evaluator` for tier-3 drift detection.
- The Langfuse-side LLM-as-a-Judge evaluator for tier 1, which runs inside Langfuse using **Google
  Gemini** (`gemini-2.5-flash`, `LlmAdapter.GOOGLE_AI_STUDIO`) configured by
  `LangfuseEvaluationInitializer` from `LangfuseConfig.Evaluation.Gemini`.

Embeddings use the OpenAI embedding model by default (`quarkus.langchain4j.embedding-model`).
Because `reuse-embeddings` is enabled, the ingested vectors are cached in `easy-rag-embeddings.json`
(project root, gitignored) and reloaded on every restart. OpenAI (1536-dimension) and
`snowflake-arctic-embed` (1024-dimension) vectors are incompatible, so delete that file when
switching between the default and the Ollama profiles.

**The three Ollama model ids live at root, under `parasol.models.ollama.*`** (`chat-model-id: granite4:micro`,
`email-model-id: qwen3:4b`, `embedding-model-id: snowflake-arctic-embed`), not under
`quarkus.langchain4j.ollama.*` — that config root only exists once `quarkus-langchain4j-ollama` is on the classpath
(`-Pollama`), so `%ollama-openai`, which never brings that extension in, couldn't read it there. The actual
`quarkus.langchain4j.ollama.*` block (timeouts, temperatures, `model-options.think`) lives entirely inside `%ollama`
and interpolates these ids; `%ollama-openai` interpolates the same root keys into its `model-name`s. See *The
zero-unrecognized-keys invariant* above — this split is why the Ollama block warned 21 times on every leg except
`-Pollama` before [#290](https://github.com/edeandrea/non-deterministic-no-problem/issues/290).

**Every named model's provider is pinned to `openai` unconditionally at root**, not just under the default profile
([#290](https://github.com/edeandrea/non-deterministic-no-problem/issues/290)). Once `quarkus-langchain4j-ollama` is
on the classpath (`-Pollama`), both providers' deployment processors are active for *every* config profile that
Maven profile builds — `%drift`, `%langfuse-ocp`, `%test`, `%ollama-openai`, not just `%ollama` — so a model
reachable through both provider namespaces needs a provider resolved in every one of them, or the build fails with
`A ChatModel or StreamingChatModel bean was requested, but since there are multiple available providers, …needs to be
set`. This bit the `%drift`-profile augmentation (which replaces the config profile outright, so `%ollama`'s and
`%test`'s pins are both inactive there) once the Ollama block's per-model sub-nodes moved from an always-active root
block into `%ollama`. `parasol-chat` and `embedding-model` already had this root pin before #290 (hence never
affected); `generate-email`, `politeness`, `claim-intake`, `session-sentiment` and `judge` needed it added.

The two Ollama profiles are **not** equivalent:
- `%ollama` switches `parasol-chat`, `generate-email`, `politeness`, `claim-intake` and the embedding model to
  `provider: ollama` (`granite4:micro`, embeddings `snowflake-arctic-embed`) — **except
  `generate-email` (and `claim-intake`, which matches it), which use `qwen3:4b` with `model-options.think: false`**,
  because it is the
  only model measured to reproduce `EMAIL_ENDING` verbatim for
  `EmailEndsAppropriatelyOutputGuardrail`, and qwen3 reasons by default (~6k tokens per email
  versus ~140 with thinking off). Note `%ollama-openai` does **not** inherit this: all four of its chat
  `model-name`s interpolate from `parasol.models.ollama.chat-model-id`, not
  from their own, so changing `generate-email`'s id moves only the Ollama-native leg. That is
  deliberate — `model-options.think` has no equivalent on the OpenAI-compatible endpoint. It also
  stubs
  `quarkus.langchain4j.openai.api-key` plus the `session-sentiment` and `judge` API keys to
  `changeme`, and disables Langfuse session scoring + startup initialization. Note
  `session-sentiment` and `judge` keep `provider: openai` pointed at the Cohere-compatible
  endpoint — they are *not* moved to Ollama; the root pin above covers them, so `%ollama` has nothing left to
  override for either.
- `%ollama-openai` only repoints the OpenAI client's `base-url` at `http://localhost:11434/v1` for
  `parasol-chat`, `generate-email`, `politeness`, `claim-intake` and the embedding model. It stubs **no** API keys
  and does **not** disable session scoring or startup initialization.

### The zero-unrecognized-keys invariant

**Boot and packaging must log zero unrecognized configuration warnings** (both `key` and `property`) ([#290](https://github.com/edeandrea/non-deterministic-no-problem/issues/290)).
One appearing is a real finding — a typo or a missing extension — not noise to read around. There is no suppression
switch: `quarkus-core` declares only `quarkus.config.fixed-at-build-time` and `quarkus.config.sources.system-only`,
and muting the `io.quarkus.config` logger would just hide the next real typo. Five structural rules keep it true:

- **Application config lives outside the `quarkus.` namespace** — `parasol.*` and `aiscoring.*` (enforced: `CodingConventionArchTests` requires every `@ConfigMapping` prefix to be `parasol…` in `org.parasol` and `aiscoring…` in `ai.scoring`, and forbids `@ConfigProperty` from naming a `parasol.*` or `aiscoring.*` key). Quarkus builds its
  known-key model for `quarkus.` from extension metadata (`META-INF/quarkus-config-doc/quarkus-config-model.json` in
  each `*-deployment` jar), so an application `@ConfigMapping` under `quarkus.` is always "unrecognized", however well
  it works. Don't put a new app config root there.
- **A key belonging to a profile-scoped extension lives in that profile's block.** `quarkus.langchain4j.ollama.*` sits
  under `%ollama` because `quarkus-langchain4j-ollama` is only a dependency under the `ollama` Maven profile; at root
  level it warned 21 times on every other build. `%ollama-openai` reads the two model ids it needs through
  `parasol.models.ollama.*` instead of the extension's own root, since that root doesn't exist there.
- **Scope LGTM settings to the dev process.** The `provided` LGTM extension contributes its build-time configuration
  in the dev application model. Packaging omits it, so `quarkus:build` warns about both properties at the YAML root.
  The shared `quarkus-maven-plugin` supplies `environmentVariables` to `quarkus:dev`. The `build` goal ignores them.
  A `%dev` block would miss both Ollama profiles, which run dev mode with `prod` active.
- **A moved or profile-scoped node needs its indentation double-checked, not just a grep for the old key.** A
  mis-indented YAML node silently becomes a sibling of the wrong parent instead of a parse error — a grep for the old
  key passes, and a *new* unrecognized key quietly takes its place. Confirm with a real boot (`quarkus:dev` is cheaper
  feedback than a full `verify`), not just a text search.
- **A profile-scoped extension's config can't be the only source of a provider pin.** Once `-Pollama` puts a second
  LangChain4j provider extension on the classpath, *every* config profile built with it — not just `%ollama` — has
  both providers' deployment processors active, so any named model reachable through both providers' namespaces needs
  its provider resolved for every one of them (see *Models* above). Moving the Ollama block's per-model sub-nodes from
  an always-active root block into `%ollama` broke the `%drift` profile's augmentation this way, since `%drift`
  replaces the config profile outright and neither `%ollama`'s nor `%test`'s provider pins apply there. The fix is a
  root-level, unconditional `provider: openai` pin for every such model, overridden inside `%ollama` only where it
  needs to be. **Run both complete builds.** A single test class can miss augmentation of other profiles,
  including the gated drift tests.

Search each complete `clean verify` log with `grep -inE 'Unrecognized configuration (key|property)'`.
Check that `quarkus:4.0.2:build` ran before interpreting an empty result. The original LGTM warnings
appeared only during packaging. See the [verification record](.tasks/gh326-quarkus4-follow-ups/PLAN.md#task-05--full-builds).

### Configuration profiles

`src/main/resources/application.yml` defines the application profiles. Maven also supplies dev process settings
in `pom.xml`, including the two LGTM variables described under [Observability](#observability).

| Profile | Purpose |
|---|---|
| `dev` | `datasource.dev-ui.allow-sql`, `parasol.dev-seed.enabled` and the intake watcher's `idle-refresh: 10s`. The LGTM, PostgreSQL and Langfuse dev services do run in dev mode, but they come from the extensions' own Dev Services defaults, not from this profile block. The GreenMail/Roundcube mail stack and `mailer.mock: false` are root-level config (see Commands) |
| `test` | Observability + Langfuse init/session scoring disabled; `compose.devservices.profiles` blanked so Roundcube doesn't start (`UiTestProfile` turns it back on); also carries the default test-group model stubbing (see *Testing* and C1/C2 there). Not active under `DriftTestProfile` (`ai.scoring.it.DriftDetectionTests`), which replaces the config profile with `drift` entirely rather than adding to it, so none of `%test`'s stubbing applies to the gated-off drift tests |
| `ollama` | Local Ollama via the Ollama extension; OpenAI/Cohere keys stubbed to `changeme`; Langfuse session scoring + startup init disabled |
| `ollama-openai` | Local Ollama via the OpenAI client (`base-url: http://localhost:11434/v1`); no key stubs, no `aiscoring` overrides |
| `drift` | Parent `langfuse-ocp`; sets `aiscoring.interaction-mode: drift-detection` |
| `langfuse-ocp` | Points at a deployed Langfuse instance; disables OTLP export and LGTM |
| `instana` | Exports OTLP to Instana instead of LGTM |
| `prod`, `openshift` | OpenShift deployment config. The schema is no longer dropped on boot (Flyway migrates it) |

**Database migrations** (#284): Flyway, not Hibernate, creates the schema; Hibernate only `validate`s it, which catches an entity
drifting from the migrations (tables, columns, types, sequences, including `claim_number_seq`'s increment), **not column defaults**.
- **Two configurations, one schema:** the app's migrations (`src/main/resources/db/migration`, `V1__baseline.sql` and
  `V2__seed_claims.sql`) on the default one, Flow's six tables (`quarkus-flow-db-migration`) on the named `flow-runtime` one, with its
  own history table. Never hand-write Flow's schema. Both set `baseline-on-migrate` with `baseline-version: 0`, since each finds the
  other's tables in `public`, and `quarkus.datasource.db-kind` is explicit because the named `flow-runtime` datasource (Flyway only,
  same database) stops the default one being implied.
- **Never edit an applied migration.** A schema change is a new `V<n>__….sql`. `V1` carries the claim-number column default and
  sequence verbatim (`start with 1000000 increment by 1009 maxvalue 99999999`).
- **`%test` cleans at every boot, on `flow-runtime` only:** Quarkus migrates `flow-runtime` first, and both configurations clean all of
  `public`, so cleaning on the default one would drop Flow's tables that had just been migrated. Dev mode doesn't clean: Dev Services'
  database outlives a live reload, and `DevClaimEmailSeeder` sends its two samples only while no claim beyond the seeded six exists.
  `clean-at-start` must never be set under `%prod` (Ollama dev mode runs as `<ai>,prod`).
- **An existing OpenShift database** from the drop-and-create days has no Flyway history: delete its PVC once.

**`parasol.intake.*` configuration** (`IntakeConfig`, `org.parasol.intake.config`):

| Key | Default | Notes |
|---|---|---|
| `enabled` | `true` | **Off only in `%test`** (`parasol.intake.enabled: false`); the Playwright and workflow tests that need it turn it on themselves (`InboxWatcherControl`, or they drive the workflow directly without the watcher) |
| `address` | `claims@parasol.com` | Bare address only (`@Email`); the `Message-ID` domain of every reply comes from it |
| `imap.host` / `.port` / `.user` / `.password` | GreenMail's host/port, the intake address, none | GreenMail runs with IMAP auth disabled |
| `folders.processing` / `.processed` / `.failed` | `Processing` / `Processed` / `Failed` | Created on first use |
| `limits.max-body-characters` | `20000` | Sent to the LLM; the stored body is never truncated |
| `limits.max-image-size` | `10M` | Larger attachments are skipped and mentioned in the reply |
| `limits.max-images` | `10` | Attachments beyond it are skipped and mentioned in the reply |
| `watcher.idle-refresh` | `1m` | **`10s` in `%dev`** only, for quick pickup of mail sent from Roundcube |
| `watcher.reconnect-delay` / `.max-reconnect-delay` | `1s` / `1m` | Doubles on every reconnect failure |
| `metrics.inbox-depth-interval` | `30s` | How often `claim.intake.inbox.depth` is measured (a gauge read would log in to IMAP on every scrape) |
| `review.publish-interval` | `250ms` | How long `ClaimReviewService` waits between publishing a reviewer's decision again while the run hasn't taken it |
| `review.max-publish-attempts` | `20` | How many publishes before the decision is given up on, the review goes back to open and the POST is a `409` |

### OpenShift deployment

`deploy-to-openshift.sh` installs Langfuse (Helm), applies `src/main/kubernetes/dependencies.yml`, then builds and
deploys the app with `-Dquarkus.profile=openshift`. It ends by printing the Roundcube and Grafana Route URLs.

- **`dependencies.yml`** holds PostgreSQL, LGTM and the mail stack, plus the `parasol-app-config` ConfigMap the app
  reads (`quarkus.mailer.host: greenmail`, port `3025`).
- **Grafana's dashboards come from two ConfigMaps.** `deploy-to-openshift.sh` creates `grafana-dashboards` from the two
  `META-INF/grafana/grafana-dashboard-*.json` files (the `roundcube-identities` pattern: one copy of the JSON, none in
  YAML), and `dependencies.yml` holds `grafana-dashboard-provisioning` (a `file` provider at
  `/otel-lgtm/grafana/conf/provisioning/dashboards/custom`). The `grafana-lgtm` Deployment mounts the provider with a
  `subPath` and the dashboards as a **directory** (no `subPath`, so a re-applied ConfigMap reaches the running pod), and
  won't start without the `grafana-dashboards` ConfigMap. The image's own provisioning files stay. Verified locally with
  podman as an arbitrary UID; not run on a cluster by the agent.
- **LGTM's Grafana needs `GF_PLUGINS_PREINSTALL_AUTO_UPDATE=false` or it shows no datasources.** Grafana 13
  (`grafana/otel-lgtm` ≥ `0.32.0`) ships the Prometheus, Loki, Tempo and Pyroscope datasources as bundled plugins
  inside the image, at `/otel-lgtm/grafana/data/plugins-bundled`. Grafana loads them fine; what breaks is that its
  background installer then tries to **auto-update** each one from grafana.com, and an update begins by deleting
  the existing directory. Those files belong to the image's uid 1000 while OpenShift runs the container as an
  arbitrary UID, so the delete fails (`unlinkat …/prometheus/1008.js: permission denied`) and the failed install
  drops the plugin that had already registered. The `grafana-lgtm` Deployment therefore pins the bundled versions
  rather than updating them. This does **not** stop the Drilldown apps installing — they aren't in the image at
  all, so they're still downloaded into `GF_PATHS_PLUGINS` on the `/data` PVC.
  - **The symptom is non-obvious:** every picker (Explore, Drilldown) offers only `-- Mixed --` / `-- Grafana --`,
    while the datasources themselves *are* provisioned and `/api/datasources` happily lists all four. They vanish
    in `/api/plugins` and `/api/frontend/settings` (what the UI actually builds the picker from), so diagnose
    there.
  - **To read Grafana's own log you need `ENABLE_LOGS_GRAFANA=true`** — the image swallows Grafana's stdout by
    default, which hides both `Failed to install plugin … permission denied` and the resulting `Could not find
    plugin definition for data source`.
  - **This is UID-specific, not universal.** A plain `docker`/`podman run` of the same image is fine: as root the
    delete succeeds and the plugin is replaced by a fresh download. Don't expect to reproduce it locally, and
    don't expect an image bump to remove the need for the env var.
  - Keep the `grafana/otel-lgtm:0.38.1` image in `dependencies.yml` in sync with
    `QUARKUS_OBSERVABILITY_LGTM_IMAGE_NAME` in `pom.xml`. Quarkus 4.0.2 defaults to `0.31.0`.
- **The two PVC-backed Deployments (`grafana-lgtm`, `non-deterministic-db`) use `strategy: Recreate`.** Their PVCs
  are `ReadWriteOnce`, so a rolling update deadlocks: the new pod can't attach the volume until the old one
  releases it, and the old one isn't terminated until the new one is ready (`Multi-Attach error for volume …`,
  then `oc rollout status` times out). Don't drop back to the default `RollingUpdate`.
- **`langfuse-web` must not be killed while it migrates.** It runs the Prisma and ClickHouse migrations *before* it
  binds `:3000`, which on a fresh install takes longer than the chart's stock liveness probe allows (20s delay, 10s
  period, 3 failures → SIGKILL ~50s in). The kill lands mid-statement, golang-migrate leaves ClickHouse's
  `default.schema_migrations` marked dirty, and **every subsequent boot then refuses outright** with
  `error: Dirty database version N. Fix and force version.` — a crash loop that no restart, redeploy or chart/operator
  upgrade clears.
  - `langfuse-helm.values.yml` therefore overrides `langfuse.web.livenessProbe.failureThreshold` (and the readiness
    one) to `60`, giving ~10 minutes of boot grace. Chart 2.2.6 exposes **no `startupProbe`** for the web pod, so
    `failureThreshold` is the only lever. The cost is that a genuinely hung *running* web pod also takes ~10 minutes
    to be restarted.
  - **Recovering a dirty marker is manual.** golang-migrate's ClickHouse driver reads
    `SELECT version, dirty FROM schema_migrations ORDER BY sequence DESC LIMIT 1` and records versions by *appending*
    a row, so `migrate force N-1` is just an insert:
    `INSERT INTO default.schema_migrations (version, dirty, sequence) VALUES (N-1, 0, toUnixTimestamp64Nano(now64(9)))`
    via `clickhouse-client` in `langfuse-clickhouse-0-0-0`, then `oc rollout restart deployment/langfuse-web`. Replaying
    a migration is safe — Langfuse's ClickHouse migrations are `ADD COLUMN IF NOT EXISTS` / `ADD INDEX IF NOT EXISTS` /
    `MODIFY QUERY`. Apply the probe fix first, or the replay gets killed the same way.
  - **Diagnose with ClickHouse, not the pod log.** The web log only ever shows the *refusal* from a later boot; the
    original failure is in `system.query_log` (`WHERE exception_code != 0`). A `Code: 210 … Broken pipe, while writing
    to socket` whose inner `/* ddl_entry=… */` statement shows `QueryFinish` means the DDL succeeded and the *client*
    died — i.e. the kubelet killed it, not ClickHouse. Cross-check with
    `oc get events | grep langfuse-web` for `failed liveness probe`.
  - The script gates on `oc rollout status deployment/langfuse-web` (and the worker) after the Helm install, so a
    broken Langfuse aborts the run instead of letting `parasol-app` deploy against it and printing success.
  - The ClickHouse operator chart is pinned to `0.0.8` — the latest release, and the version Langfuse's own
    `examples/minimal-installation` prescribes. Dirty-migration crash loops are **not** an operator version problem;
    don't go bumping it.
- **The mail stack mirrors `compose-devservices.yml`:** same images and tags, same environment variables. Change
  both together.
  - **GreenMail** is internal only (ClusterIP Service for SMTP 3025, IMAP 3143 and the API on 8080; no Route). It keeps
    mail in memory, so a pod restart loses every mailbox. That's deliberate: GreenMail has no persistent store
    (`greenmail.preload.dir` only loads `.eml` files at startup), and claim data lives in PostgreSQL anyway.
  - **Roundcube's `parasol_identities` plugin** (`src/main/docker/roundcube/`) gives the six seeded claimants' identities
    their names, so mail they send from Roundcube goes out as `Marty McFly <marty.mcfly@email.com>`. `user_create` names a
    new user, and `login_after` fills the name of any mapped identity whose name is empty at every login (a name set in
    Settings → Identities is never overwritten). The address → name map, `config/parasol-identities.php`, must follow the
    claimants in `import.sql`. Compose mounts the three files read-only; on OpenShift `deploy-to-openshift.sh` creates the
    `roundcube-identities` ConfigMap from the same files, so there is one copy. **The plugin can't be mounted into
    `/var/www/html/plugins`:** the runtime would create that directory root-owned and the image's entrypoint (as
    `www-data`) couldn't copy Roundcube's own plugins into it. It is mounted under `/usr/local/share/parasol/plugins`, and
    `entrypoint-tasks/post-setup/10-parasol-identities-plugin.sh` (run by the image's entrypoint) symlinks it in. The
    one `Failed to load plugin file … parasol_identities.php` line in the startup log comes from the entrypoint's DB
    initialization, which runs before that link exists; it is harmless.
  - **Roundcube** is exposed through an edge-TLS Route; log in as any address with any password. It runs under the
    restricted SCC (arbitrary UID) only because `ROUNDCUBEMAIL_DB_DIR=/tmp/roundcube-db` moves its SQLite DB off the
    `www-data`-owned `/var/roundcube`. There is no volume, so sessions and settings are lost on restart.
- The app's `app.openshift.io/connects-to` annotation (`%openshift` in `application.yml`) names **Deployments**, not
  Services: `non-deterministic-db,grafana-lgtm,greenmail,langfuse-web` (the LGTM Service is `lgtm`, its Deployment
  `grafana-lgtm`). Roundcube's Deployment carries its own `connects-to: greenmail`.

### Environment variables

| Variable | When it is needed |
|---|---|
| `OPENAI_API_KEY` | Default profile — `parasol-chat`, `generate-email`, `politeness`, `claim-intake`, embeddings |
| `COHERE_API_KEY` | Default profile — `session-sentiment` and `judge` |
| `GEMINI_API_KEY` | Only when `LangfuseEvaluationInitializer` runs (`initialize-on-startup`); it throws `IllegalStateException` if absent |

Under `-Pollama` none of these are required — the OpenAI and Cohere keys are stubbed to `changeme`
and `LangfuseEvaluationInitializer` is switched off.

Under `-Pollama-openai`, the OpenAI client needs a nonempty `OPENAI_API_KEY` even for local Ollama.
- `quarkus:dev` and the documented packaged launch use `quarkus.profile=ollama-openai,prod`.
  `COHERE_API_KEY` supplies `session-sentiment` and `judge`. Startup initialization needs `GEMINI_API_KEY`.
- Surefire and Failsafe use `quarkus.test.profile=ollama-openai,test`. The `%test` defaults disable
  session scoring and initialization. `LangfuseExportTestProfile` enables both with a stub Gemini key
  and WireMock for the Cohere models. CI sets all three environment variables to `change-me`.

### Observability

OpenTelemetry + Micrometer. Dev mode uses the LGTM dev service (Grafana/Loki/Tempo/Prometheus).
The `grafana/otel-lgtm` image ships Prometheus as its metrics store, not Mimir, despite the "M" in LGTM.
Traces are also exported to Langfuse via the `quarkus-ai-telemetry-langfuse` extension.

**Two Grafana dashboards**, in `src/main/resources/META-INF/grafana/` (dev mode provisions every
`grafana-dashboard-*.json` there at Dev Service startup, via `io.quarkus.observability.testcontainers.GrafanaUtils`; on the
cluster the ConfigMaps in *OpenShift deployment* do), linking to each other:
- **Parasol Claim Intake** (`grafana-dashboard-claim-intake.json`, uid `parasol-claim-intake`): every `claim.intake.*`
  meter in rows (what came in, pipeline health, agent and routing quality, review loop, mail and operations) plus Flow's
  `quarkus_flow_*` meters for `workflow="claim-intake"`. Its link to the AI dashboard presets `var-ai_service` to the intake's agents.
- **Parasol AI** (`grafana-dashboard-ai.json`, uid `parasol-ai`): `gen_ai_client_*`, `langchain4j_aiservices_*` and
  `guardrail_*`/`tool_guardrail_*`, with `$ai_service` and `$model` variables. **`gen_ai_*` carries no AI service**
  (`ai_service_class_name` is always `none`), so tokens, latency and cost are per model only; `guardrail_*` labels the
  service with its fully qualified name, `langchain4j_aiservices_*` with the simple one (the guardrail queries match
  `.*\.${ai_service:regex}`). `gen_ai_client_estimated_cost_total` and `tool_guardrail_invoked_total` are named by the translation
  rules, never seen: an Ollama model has no price and no tool call ran.
- **The panels query the OTLP-translated names.** Metrics reach Prometheus by OTLP push only (the OTel bridge,
  `quarkus-micrometer-opentelemetry`): dots become `_`, counters get `_total`, timers are `…_seconds_{bucket,count,sum}`,
  and summaries are `…_<unit>_*`. Quarkus 4.0.2 sets the bridge's base time unit to seconds, so duration panels
  use Grafana's `s` unit. Guardrail percentiles use `guardrail_timed_percentile_seconds`. A series appears only after its first increment.
- **The dev scrape is off.** The shared Maven plugin sets `QUARKUS_OBSERVABILITY_LGTM_FORCE_SCRAPING=false`
  alongside `QUARKUS_OBSERVABILITY_LGTM_IMAGE_NAME`. Keep `quarkus-micrometer-registry-prometheus` for
  `/q/metrics`. Scraping it into LGTM would duplicate the bridge's OTLP metrics. For dev launches that bypass Maven,
  set both variables in the [dev run configuration](README.md#observability). To verify delivery, check
  Prometheus targets and the increase in `http_server_requests_seconds_count` across OTLP exports.
  The [three dev runs](.tasks/gh326-quarkus4-follow-ups/PLAN.md#task-02--lgtm-configuration-and-otlp-delivery)
  each showed zero scrape targets and exactly three additional GETs on one series after three requests.
- **Histogram queries need finite buckets.** `IntakeMetrics` sets explicit `serviceLevelObjectives` on intake timers
  and summaries. `DashboardTimerFilter` supplies defaults for the three extension timers charted with p50/p95.
  The model and AI service timers span 10 ms to 10 min. Flow workflow durations span 1 s to 7 days to include review waits.
  Without those boundaries the bridge exports only `+Inf` for these timers, leaving `histogram_quantile` unable to
  estimate a percentile.
- **`GrafanaDashboardTests`** (plain JUnit over the two resources) fails when a `claim.intake.*` meter in `IntakeMeterSchema`
  (shared with `IntakeMetricsTests`) has no panel, a panel's datasource isn't uid `prometheus`, a panel id repeats, the
  dashboards don't link to each other, a duration panel uses the wrong unit, or a query groups by an identifying label. **A new intake meter needs a panel.**
- **Use the intake dashboard's Workflow row for `claim-intake`.** Dev also provisions Flow's bundled dashboard
  and the Quarkus built-ins ("Quarkus Micrometer OpenTelemetry" covers JVM, HTTP and Agroal). AI quality observability beyond the metrics is Langfuse (see *AI quality layer*).

## Testing

Test layout mirrors main: `src/test/java/org/parasol/...` and `src/test/java/ai/scoring/...`, plus the test-only
`org.parasol.testing` (the shared test profiles), `org.parasol.testing.mail` (GreenMail helper) and `org.parasol.ui` (Playwright).

- `@QuarkusTest` + `@InjectMock`/`@InjectSpy` + `dev.langchain4j.test.guardrail.GuardrailAssertions`
  for guardrail tests.
- REST Assured for REST; the websocket chat-routes client (`WebsocketChatRoutes.newClient(...)`)
  for chat tests (`ClaimWebsocketChatBotTests`).
- Playwright E2E tests in `org.parasol.ui`, extending the `@UiPlaywright` `PlaywrightTests` base
  class (records video to `target/playwright`). They all share `UiTestProfile` (one boot): Quinoa's `EnableAndRunTests`
  overrides, plus un-stubbing `parasol-chat` and the embedding model back to real (with real Easy RAG ingestion at boot,
  because `ClaimsDetailPageTests.pageLoads` talks to the real chat bot) via the `parasol.models.*` indirection (see
  [Models](#models)). `claim-intake` needs no override here: the `%test` config profile already pins it on WireMock, the
  same as every other test. WireMock itself is connected globally (`org.parasol.testing.GlobalTestResources`), not per
  profile.
  - **`ClaimReviewPanelPageTests`** is why `claim-intake` stays on WireMock there: the review
    panel only renders its buttons for a claim whose review is genuinely open (`ClaimReviewState.open`), which only a real
    waiting `ClaimIntakeFlow` run produces. It drives a real email through `IntakeScenario` to get one, then uses the
    panel: the controls (every "Ask customer" checkbox, the edit fields, Submit/Request more information and Regenerate)
    are absent for an `In Process` and a `Pending Information` claim and present for `Pending Review`; submitting an
    edited claim persists the edit and removes the controls; checking "Ask customer" disables that field and moves the
    claim to `Pending Information` with the read-only list of what was asked; Regenerate shows the new sentiment; a `409`
    (forced with a Playwright route) reloads the claim and remounts the panel, which re-reads the review so the next submit
    uses the current version. All
    through the real endpoints, not stubs. The status labels/filters are covered against two directly-persisted fixture
    claims, no Flow run needed for that one.
  - **`RoundcubeClaimIntakeE2ETests`** (task 12, #261) runs the whole demo through the real Roundcube: Marty McFly (a seeded
    claimant, so the `parasol_identities` plugin gives his mail a named `From`) sends a claim, with a photo, from Roundcube;
    the real IMAP IDLE watcher picks it up; he reads the replies in Roundcube and replies there; a reviewer decides in the
    review panel. Three scenarios: a complete claim, a claim missing its location that his reply completes, and a reviewer
    who asks for the category. Only `claim-intake` is stubbed (`ChatStubs`, matching on the last message: a marker in the
    body Playwright types). It reuses `UiTestProfile`, with no profile of its own:
    - Roundcube is the Compose service itself (see Commands), on `parasol.mail.roundcube-port`. `org.parasol.testing.mail.Roundcube`
      drives it (log in, compose with an attachment, wait for a message, open the newest, reply above the quote). Its
      selectors are Roundcube 1.7's elastic skin; Roundcube shows a reply's HTML part, so a listed item is an `li`. The browser
      context outlives a test, so logging in first logs out of an earlier test's session.
    - **The watcher is started by the test**, not by config: `%test` keeps `parasol.intake.enabled=false`, and the test-only
      `org.parasol.intake.mailbox.InboxWatcherControl` (same package, so it can call `ClaimsInboxWatcher`'s package-private
      `start()`/`stop()`) turns it on in `@BeforeEach`, after `IntakeScenario.reset()` deletes the claims user, and off in
      `@AfterEach`. The other UI classes never see a live watcher, which would race their `IntakeScenario.submit`.
    - Marty already has seeded claim 1, so `IntakeScenario.awaitClaimOf` would return it at once; the test uses
      `awaitNewClaimOf` (newest claim beyond the six seeded ones).
    - It must pass under both CI legs with only stub keys; locally, `-Pollama-openai` needs `OPENAI_API_KEY`, `COHERE_API_KEY`
      and `GEMINI_API_KEY` set to anything, as CI sets them.
- `ai.scoring.it.DriftDetectionTests` is annotated with the custom meta-annotation
  `ai.scoring.it.DriftDetectionTest`, which combines `@QuarkusTest` with **four** independent
  enablement conditions, each carrying its own `disabledReason`:
  `@EnabledIfConfig(named = "aiscoring.interaction-mode", matches = "drift-detection")`
  (`io.quarkus.test.junit.condition.EnabledIfConfig`, which ships with Quarkus itself — not
  `@EnabledIfApplicationProperty`, and there is no local copy of the condition classes),
  `@EnabledIfSystemProperty(named = "quarkus.profile", matches = "drift")`,
  `@EnabledIfEnvironmentVariable(named = "OPENAI_API_KEY", matches = ".+")` and
  `@EnabledIfEnvironmentVariable(named = "COHERE_API_KEY", matches = ".+")`. The annotation also
  nests `DriftTestProfile implements QuarkusTestProfile`, which returns the `drift` config profile.
  The CI matrix selects `ollama` or `ollama-openai`, so the drift tests are skipped. The placeholder
  keys satisfy the nonempty checks but cannot authenticate a real drift run.
- `NotificationServiceTests.emailSendsWhenUserExists` is `@DisabledIfSystemProperty(named =
  "quarkus.test.profile", matches = ".*ollama-openai.*")` — it runs everywhere **except** the
  `%ollama-openai` leg. It is the only test that drives the real `GenerateEmailService` through all
  four output guardrails end to end. **The gate is model capability, not the #228 guardrail bug,
  which is fixed** (`EmailOutputGuardrailChainTests` covers that).
  `EmailEndsAppropriatelyOutputGuardrail` requires the body to end with
  `GenerateEmailService.EMAIL_ENDING` **verbatim**, and most small models reflow it — `granite4:micro`
  collapses the three disclaimer lines onto one and adds a space after `"Sincerely,"`, so the
  guardrail reprompts until max-retries. Measured identical for `llama3.2:latest`, `ministral-3:3b`
  and `qwen2.5:3b`. `qwen3:4b` is the one that reproduces it (5/5 runs), which is why
  `generate-email` uses it under `%ollama` — see the Models section. `%ollama-openai` can't follow:
  it reaches Ollama over the OpenAI-compatible endpoint, where `model-options.think` doesn't exist,
  and a thinking qwen3 spends ~6k tokens per email (minutes on a 4 vCPU runner). `qwen3:4b-instruct`
  was tried and rejected: its 256K context blows the test's 5-minute transaction budget even at
  `num-ctx=8192`. **Don't re-enable the last leg by relaxing the guardrail** — the system prompt and
  the reprompt both say "EXACTLY as it appears below", and enforcing that is the point of the demo.
- **Mocking LLM calls:** the Quarkus WireMock dev service, connected globally (`org.parasol.testing.GlobalTestResources`)
  and injected as a `WireMock` field. The `%test` config profile repoints the relevant
  `quarkus.langchain4j.openai.*.base-url`s (`parasol-chat`, `claim-intake`, the unnamed/embedding client) at
  `http://localhost:${quarkus.wiremock.devservices.port}/v1`; `LangfuseExportTestProfile` adds `session-sentiment` and
  `judge` for the session-scoring tests, then stubs the OpenAI-compatible `/chat/completions` endpoint. Stubs are
  registered programmatically in `@BeforeEach`; there are no WireMock mapping files. (`src/test/resources` only holds
  `seed/claim-images/empty-for-tests.jpg`, an empty file for `ClaimImageSeederTests`; WireMock reads only its
  `mappings/` and `__files/` subdirectories, so it's unaffected.)
- **Every distinct `@TestProfile` class is a full application boot.** Quarkus restarts the application, and with it the Dev
  Services (Postgres, GreenMail, Langfuse, WireMock), whenever the profile class changes, which is most of this suite's
  run time. Quarkus already runs the classes grouped by profile (`QuarkusTestProfileAwareClassOrderer` is registered as a
  global `ClassOrderer` by default; `quarkus.test.class-orderer` sets its secondary order), so classes with matching resources
  can share a boot within each profile. **Avoid adding a profile for one test.** Put additive configuration in the
  `%test` config profile (the bare group) or an existing `@TestProfile`.
  **A change in test resources can also trigger a restart.** Quarkus compares each class's resources from
  `@QuarkusTestResource` and `@WithTestResource` (`TestResourceManager.testResourcesRequireReload`).
  WireMock and Toxiproxy are registered once, globally, by `org.parasol.testing.GlobalTestResources` (a plain holder class
  carrying `@QuarkusTestResource(WireMockServerConnector.class)` and `@QuarkusTestResource(ToxiproxyTestResource.class)`
  directly — **not** `@ConnectWireMock`), so these two resources contribute the same entries to every class's
  reload key, and `WireMock`/`Toxiproxy` fields are still injected. **This keeps the boot count from fragmenting on these two
  resources — it does not mean their Dev Service containers survive across boots.** Measured directly (2026-11-03,
  `-Pollama verify` log): both the WireMock Dev Service and the Toxiproxy container restart once per boot (3 times total)
  regardless of this `GLOBAL` scope, because a `@TestProfile` change still forces a new `FacadeClassLoader`/augmentation,
  and a Dev-Service-backed test resource is tied to that build, not to `TestResourceManager`'s JUnit-level
  resource-identity comparison. `GLOBAL` scope only guarantees every class in a boot shares the same reload key (so the
  resource doesn't itself split the group into more boots) — it's not a mechanism for sharing a container *across* boots.
  Toxiproxy costs ~8.3-8.9s per boot (~25s/run for a container only `ClaimsInboxWatcherTests` needs); not worth chasing
  further, since scoping it to just that class would give it a different resource signature than its ~53 siblings and
  fragment the bare `%test` group back into two boots — undoing the consolidation to save a smaller amount.
  **`@ConnectWireMock` can't be put on a holder class for
  this:** it's a meta-annotation, and `TestResourceManager.getUniqueTestResourceClassEntries` only discovers
  meta-annotations by reflecting over a test class's own superclass chain, enclosing-class chain and `@TestProfile` class
  (`collectMetaAnnotations`) — never over an unrelated class, even though the Jandex-indexed direct-annotation path would
  otherwise see it (it explicitly skips annotation types in `keepTestResourceAnnotation`). With no profile class for the
  default test group there is nowhere to hang `@ConnectWireMock`, so `WireMockServerConnector` is registered directly.
  Filed upstream as [quarkusio/quarkus#58084](https://github.com/quarkusio/quarkus/issues/58084) — revert to
  `@ConnectWireMock` on the holder once that's fixed.

  **Keep all five Playwright classes on one boot per Maven profile.** Quarkus 4.0.2 compares and renders array-valued
  resource settings by content ([#57465](https://github.com/quarkusio/quarkus/pull/57465)), so the default
  `--disable-gpu` argument works again. Quarkus Playwright 4.0.1 separately added `restrictToAnnotatedClass = true`
  ([#265](https://github.com/quarkiverse/quarkus-playwright/pull/265)). A direct `@WithPlaywright` on the base class
  therefore forces a restart for each subclass, even with identical settings.

  [`@UiPlaywright`](src/test/java/org/parasol/ui/UiPlaywright.java) registers a `MATCHING_RESOURCES` resource on
  `PlaywrightTests`. Quarkus 4.0.2 looks only one level deep for resource annotations. The resource reads the fixed
  `@WithPlaywright` settings from the wrapper and passes them to the same `QuarkusPlaywrightManager` that handles
  Dev Services context, startup, injection and shutdown. Recheck discovery after
  [#58225](https://github.com/quarkusio/quarkus/pull/58225). Remove the wrapper when the extension shares a boot
  for identical settings, isolates different settings and leaves unrelated tests free of Playwright.

  Expect **three application starts and three stops** in each standard Ollama `verify` run. Surefire can
  announce `ClaimImagesPageTests` before the Langfuse export profile shuts down. Count from the next Quarkus
  startup through the `RoundcubeClaimIntakeE2ETests` summary. No shutdown should occur in that interval.
  The three groups are
  - **none** (the bare `%test` group): everything whose models are stubbed or never called — the intake tests, the tests
    of what the intake stores, `DriftDetectionOutputGuardrailTests`, `LangfuseDatasetSampleLoaderTests`,
    `DriftDetectionChatRouteExceptionHandlerTests`, and every other class with no `@TestProfile`. The model stubbing
    (stub keys, Easy RAG ingestion off, `claim-intake`/`parasol-chat`/the default OpenAI model/embeddings on WireMock with
    their providers pinned), Hibernate statistics and the 100 ms span-export interval all live directly in the `%test`
    config profile of `application.yml` now — there is no profile class carrying them. **No test in this group may
    `@InjectMock`/`@InjectSpy` an intake agent, or call `QuarkusMock.installMockForType`/`installMockForInstance`** (enforced by `IntakeTestArchTests`): quarkus-langchain4j resolves and unwraps a sub-agent once, when the root agent is
    built, so a mock installed while the root is built can stay baked into it for the rest of the application's life —
    and this group is one boot shared by every intake test class (and everything else with no `@TestProfile`, ~54 classes
    total). Today none do; every agent runs as a real bean against WireMock, which is what keeps the whole topology on the
    tested path. A test that must mock one needs its own `@TestProfile`, and another boot.
  - **`org.parasol.testing.LangfuseExportTestProfile`** (`implements QuarkusTestProfile` directly — the `%test` stubbing
    applies on its own, with no superclass needed): the build-time Langfuse exporter (`AI_ONLY`), session scoring, dataset
    creation and startup initialization, for `LangfuseSessionScoringServiceTests` and `IntakeLangfuseDeliveryTests`. The
    intake never ends a chat scope, so its runs aren't scored.
  - **`org.parasol.ui.UiTestProfile`** runs every Playwright test. It starts Roundcube and disables the
    Langfuse Dev Service (`quarkus.ai-telemetry.langfuse.devservices.enabled=false`), saving six containers.
    Closing a chat still triggers an observation lookup before `LangfuseSessionScoringService` checks
    `score-session`. The UI profile's placeholder URL (`localhost:0`) explains the background
    `Failed to fetch observations` warnings. The scorer recovers with an empty list.
- **C1 — multiple active profiles resolve right-to-left, the opposite of intuition.**
  `io.smallrye.config.ProfileConfigSourceInterceptor` reverses the profile list before resolving, and the pom sets
  `quarkus.test.profile=ollama,test` / `=ollama-openai,test`, so **`%test` always wins over `%ollama` and
  `%ollama-openai`**, not the other way round. Any key added to `%test` therefore silently overrides both Maven profiles —
  this is *why* the model stubbing in `%test` works at all (it has to beat `%ollama`'s `provider: ollama`), and it's also
  why `parasol.models.provider` / `parasol.models.base-url` (the indirection `UiTestProfile` reads to recover "the real
  model" under whichever Maven profile is active) are owned by the Maven profiles (`%ollama`, `%ollama-openai`, and the
  root default), never by `%test`. Be careful adding anything new to `%test`: it is not scoped to "test mode on top of
  whatever Maven profile is active" the way you'd expect — it's on top, and in charge.
- **C2 — named OpenAI clients do not inherit the unnamed client's config.** Each named config group
  (`quarkus.langchain4j.openai.<name>.*`) carries its own `@WithDefault` `base-url`/`api-key`
  (`LangChain4jOpenAiConfig.OpenAiConfig`), and `OpenAiRecorder` resolves `defaultConfig()` vs `namedConfig().get(name)`
  with no fallback between them. `application.yml` proves it by repeating the keys everywhere (`generate-email` repeats
  `api-key`; `%ollama-openai` repeats `base-url` for all four chat models). So stubbing the unnamed
  `quarkus.langchain4j.openai.base-url`/`api-key` does **not** touch `generate-email` or `politeness` — that's
  deliberate: those two keep real keys and real models, by design (see *No live coverage is lost* in the test-profile
  consolidation history), so `NotificationServiceTests.emailSendsWhenUserExists` keeps exercising a live model. The
  `embedding-model` segment *is* part of the unnamed client, so it does need stubbing there.
- **A WireMock-backed profile must also pin the provider.** Redirecting `...openai.*.base-url` is
  not enough: `%ollama` sets `quarkus.langchain4j.parasol-chat.chat-model.provider: ollama` (and the
  same for `embedding-model`), so under `-Pollama` the request never goes near the OpenAI client and
  the stub is silently bypassed — the test then runs against a real model and inherits its
  non-determinism. `%test` therefore also sets `quarkus.langchain4j.parasol-chat.chat-model.provider=openai`,
  `quarkus.langchain4j.claim-intake.chat-model.provider=openai` and
  `quarkus.langchain4j.embedding-model.provider=openai`. They look redundant under the default
  profile; they are not — and per C1, `%test`'s pin always wins over `%ollama`'s. This is what made
  `LangfuseSessionScoringServiceTests` flaky before this was in place — llama3.2
  decided to call `updateClaimStatus`, which produced a second `GENERATION`. `UiTestProfile` has to reverse the pin back
  to `${parasol.models.provider}` for `parasol-chat` and the embedding model, since it needs them real.
- **Easy RAG in WireMock-backed profiles:** `%test` repoints the default
  `quarkus.langchain4j.openai.base-url` at WireMock (for `DriftDetectionChatRouteExceptionHandlerTests` and
  `LangfuseSessionScoringServiceTests`), so it also sets `quarkus.langchain4j.easy-rag.ingestion-strategy: "OFF"` —
  **quoted**, because YAML 1.1 parses an unquoted `OFF` as the boolean `false`, which then fails to convert to the
  `IngestionStrategy` enum at boot (`SRCFG00049: Cannot convert false to enum class …IngestionStrategy`) for every test
  class on the affected profile, not just one. Otherwise Easy RAG ingests the policy documents at boot, calling
  `/v1/embeddings` before the `@BeforeEach` stubs exist. With `OFF` the in-memory store starts empty and
  `easy-rag-embeddings.json` is neither read nor written; queries are still embedded at chat time, so those tests keep a
  1536-dimension `/v1/embeddings` stub. `UiTestProfile` overrides it back to `"ON"` (set as a plain Java `String` literal
  in `getConfigOverrides()`, so it never goes through YAML parsing and the boolean-coercion trap doesn't apply there).
- **Easy RAG with stub keys:** `OFF` matters for the tests that only need the stub keys
  (`DriftDetectionOutputGuardrailTests`, `LangfuseDatasetSampleLoaderTests`) too. Under the default profile, boot-time
  ingestion would call the real OpenAI embeddings API with the `changeme` stub key and fail startup with a
  401 (`AuthenticationException`); under `-Pollama-openai` it would call an Ollama that may not be running.
  Under the default profile it only ever passed when a cached `easy-rag-embeddings.json` let `reuse-embeddings`
  skip ingestion.
  Neither test uses RAG.
- **Langfuse is not mocked.** `DriftDetectionOutputGuardrailTests`, `LangfuseDatasetSampleLoaderTests`
  and `LangfuseSessionScoringServiceTests` inject the real `LangfuseOperations` against the Langfuse
  dev service, creating and tearing down real datasets/items around each test. Their fixtures and
  assertions still go through `api()` (`api().datasetItems()`, `api().observations()`,
  `api().scoresV3()`) — that is test-fixture code that predates the operations layer covering those
  domains, not a gap in the layer.
- AssertJ + Awaitility; Mockito is attached as a `-javaagent` in the surefire/failsafe config.
- **Architecture rules are ArchUnit** (`com.tngtech.archunit:archunit-junit6`, [#232](https://github.com/edeandrea/non-deterministic-no-problem/issues/232)):
  `@ArchTest static final ArchRule` fields in package-private `*ArchTests` classes carrying `@AnalyzeClasses`, each with a
  `.because("…")` so a failure explains itself.
  - **An ArchUnit class is named `*ArchTests`, and no other class is.** The rules can't share a package (the `ai.scoring`
    ones stay there so they go with the library), so the suffix is the one handle for all of them:
    `./mvnw test -Dtest='*ArchTests'` runs every rule in seconds, with no application boot. `TestNamingArchTests` enforces it both ways, and that
    every class declaring a test ends in `Tests` (surefire's includes: a `FooSpec` or `FooIT` would silently never run).
  - **They are the one exception to the AssertJ convention:** declarative rules that fail with ArchUnit's own
    `AssertionError` (`Architecture Violation … Rule '…, because …' was violated`, then one line per offending reference
    with its source line), not hand-written assertions.
  - They are plain classes, never `@QuarkusTest`, so they add no application boot. ArchUnit's own JUnit engine runs
    them under surefire next to Jupiter; each rule is a test case named after its field.
  - **A rule lives in the package it would travel with**, found by asking where its `that()` side lives: `ai.scoring`'s own rules
    (`ScoringBoundaryArchTests`, `ConversationLayeringArchTests`) in `ai.scoring`, the intake's internals (`IntakeArchTests`: package
    shape and cycles, the agent opt-outs, run creation, JSON-safe run data; `IntakeTestArchTests`: no agent mocks) in `org.parasol.intake`,
    and anything that would still apply with the intake gone (`DomainBoundaryArchTests`, `FlowBoundaryArchTests`, `InterceptedMethodArchTests`,
    `CodingConventionArchTests`, `RestAndPersistenceArchTests`, `PanacheMethodReferenceArchTests`, `TestNamingArchTests`) in `org.parasol.architecture`.
    Rules 1 to 3 and the intake's package rules read main code only (`ImportOption.DoNotIncludeTests`); the test-code rules say so explicitly,
    and `FlowBoundaryArchTests` reads both.
  - A new rule is shown failing once on a scratch violation before it's kept, and an exemption is written positively
    (`…that().areAnnotatedWith(X).should().beDeclaredInClassesThat()…`) so `failOnEmptyShould` stays on.
  - `src/test/resources/archunit.properties` keeps `archRule.failOnEmptyShould=true`: a rule whose `that()` matches no
    class (after a package rename, say) fails instead of passing with nothing checked. Don't turn it off.
  - **`noClasses()…should().x().andShould().y()` forbids `x` and forbids `y` separately**, it is not "x and y together".
    For a combined condition pass one predicate: `dependOnClassesThat(resideInAPackage("a..").and(resideOutsideOfPackage("a.b..")))`.
- **Mail tests read the real GreenMail** from `compose-devservices.yml` (every test run starts it) through the
  injectable `org.parasol.testing.mail.GreenMailMailbox` bean. There is no mail mock.
  - **Reading is IMAP** (Angus Mail, version from the Quarkus BOM; compile scope since `ClaimsMailbox` uses it too):
    `messages(address)` reads one INBOX, `awaitMessage(address, atMost)` polls with Awaitility and returns the first message, and `allMessages()` reads
    every known user's INBOX. Messages come back as the `ReceivedEmail` record (`from`, `to`, `subject`, decoded
    `body` with `\r\n` line endings, and `headers` keyed in lower case, read with `firstHeader(name)`). The body is
    the message's `text/plain` content, or the first `text/plain` part of a multipart one that isn't an attachment (the
    intake's templated replies are multipart/alternative). A message without one throws `MailboxAccessException`.
  - **Purging, listing and deleting users is the GreenMail REST API** (`POST /api/mail/purge`, `GET /api/user`,
    `DELETE /api/user/{address}`), because IMAP only sees one mailbox at a time. The API returns messages only as raw MIME, which is why reading doesn't use it.
  - **Auth is disabled,** so any password logs in and an unknown address is just an empty INBOX (no error). IMAP
    logins and deliveries create users; purging removes mail, not users or folders. `deleteUser(address)` removes the
    user with its folders too, which is how `ClaimsMailboxTests` starts every test with only an empty claims INBOX.
  - Host and ports are `@ConfigProperty` constructor parameters: `quarkus.mailer.host`, plus `parasol.mail.imap-port`
    and `parasol.mail.greenmail-api-port`, which the Compose labels map in. Test code injects config properties
    directly; the `@ConfigMapping` convention is for main code.
  - **Purge in `@BeforeEach`,** not `@AfterEach`, so mail from other test classes can't leak into "no email sent"
    assertions (`NotificationServiceTests.assertNoEmailSent` checks `allMessages()` is empty).
  - `GreenMailMailboxTests` covers the helper with the app's own `Mailer`, no LLM: mailbox isolation and purge.
- **Dashboard tests** (`org.parasol.intake.observability`): `GrafanaDashboardTests` and the `IntakeMeterSchema` it shares with
  `IntakeMetricsTests` (see *Observability*). `IntakeMetricsTests` pins the intake's bucket boundaries.
  `DashboardTimerFilterTests` checks that AI and Flow timers get finite buckets and that explicit settings take precedence.
- **Claims mailbox tests** (`org.parasol.intake.mailbox`): `ClaimsMailboxTests` sends real MIME messages over SMTP with
  Jakarta Mail (the app's `Mailer` can't build multipart/alternative or set arbitrary headers) and reads them back
  through `ClaimsMailbox`: plain text, HTML-only, alternative, image and skipped attachments, auto-reply, bounce and list headers, quoted
  text, find by `Message-ID` and moving between folders. `QuotedTextTests` and `HtmlTextTests` are plain unit tests.
  `IntakeExtensionsTests` checks the app boots with the agentic and quarkus-flow extensions, Flow's persistence is available, and
  an instance that's never started isn't active. They share the bare `%test` group (stub keys, Easy RAG ingestion off).
- **Inbox watcher tests** (`ClaimsInboxWatcherTests`, `org.parasol.intake.mailbox`): each test builds its own `ClaimsInboxWatcher` with short timings and a mocked `Event<EmailReceived>`. It can't be `@InjectMock ClaimIntakeDispatcher`: `@InjectMock` disables the observers declared on the mocked bean (quarkusio/quarkus#11122; `@InjectSpy` keeps them, since #51790), so the mock would never be notified. Network faults (connection dropped, silent, unreachable) come from a **Toxiproxy** Testcontainers container, because WireMock only speaks HTTP: `ToxiproxyTestResource` (a `QuarkusTestResourceLifecycleManager`, registered globally by `org.parasol.testing.GlobalTestResources`, so it starts once for the whole run) starts it, and `org.parasol.testing.mail.Toxiproxy` drives it. Its upstream is GreenMail's mapped IMAP port through `host.testcontainers.internal`, since GreenMail is a Compose container. Only the watcher's IDLE session goes through the proxy. Track [quarkus-network-faults#14](https://github.com/quarkiverse/quarkus-network-faults/issues/14) (IMAP support): it may replace this.
- **Intake workflow tests** (`ClaimIntake*Tests` in `org.parasol.intake.workflow` and its sub-packages, `dispatch` and `failure`; tests sit in the package of what they test) run the real `ClaimIntakeFlow`
  against the Compose GreenMail and a WireMock model, one test per rule: new claims, pending claims and replies, the
  review (supersede, the decision race, both decisions, a fault in a decision step), the policy rules, `resolveClaim`, and the
  starter (it doesn't wait; per-sender order). They share the bare `%test` group (one boot; it also pins `claim-intake` to WireMock and turns Hibernate statistics on, so every test of what the intake stores or loads uses it too, and **a new intake test needs no profile of its own**: adding one would be another full application boot) and:
  - `IntakeScenario` (`org.parasol.intake`, an `@ApplicationScoped` test helper) sends a real MIME message to the claims address, moves it to
    the processing folder and calls `ClaimIntakeDispatcher.submit`, as the watcher will; it also reads replies, finds a
    claim's waiting run, simulates claiming the review (`claimReview`, the same `reviewRunId` → `decidingRunId` move the
    real `ClaimReviewService` does — these workflow-level tests exercise the decision steps directly, not through the
    REST layer, so the simulation stays), publishes decisions with `publishUntilWoken` (the workflow-level helper for tests that bypass `ClaimReviewService`, so they skip `ClaimReviewService`'s own retry, which `ClaimReviewServiceTests` covers. A decision published the moment a
    run says `WAITING` can be lost, so it republishes, through Awaitility every 250 ms within `WAIT`, until the run takes
    it: it leaves `WAITING`, or `decidingRunId` no longer names it. The second condition matters: a decision that faults
    and puts the claim back in review can be back in `waitReview` between two polls, and a republish would then hand it a
    second decision, which is how `aFaultInTheDecisionStepPutsTheClaimBackAndTheSameRunWaitsAgain` failed on slow CI
    runners. Callers claim the review first), and cleans up (every Flow run canceled, claims beyond the six seeded ones,
    recorded emails and intake state). Its persisted-run checks (`persistedRunCount`, `isPersisted`, `allPersistedRunCount`,
    `agenticRunIds`) go through `PersistedRuns`, which reads Flow's `PersistenceInstanceReader.scanAll`/`find` over
    `WorkflowApplication.workflowDefinitions()`: the database, so a leaked run no live instance points at still shows. Usable since
    quarkus-flow 1.4.0 (#1155: it threw for a run whose task ran twice; sdk-java#1816: reading left `PENDING` stand-ins). It replaced
    `FlowRows`' native SQL; task rows go with their instance and the intake stores no events, so neither is counted. Two races to know:
    `scanAll` must run outside any transaction (it begins its own, which needs a request context: `PersistedRuns` is
    `@ActivateRequestContext`), and a run that ends mid-scan makes Flow's JPA reader throw a `NullPointerException` (its row is gone
    before the lazy read of its input), so a scan is retried. Cleanup cancels `definition().activeInstances()` from memory instead of scanning.
    `IntakeFlowTestBase` asserts after every test that no run of any workflow is left persisted. It also owns the tests' database reads and fixtures, as `@Transactional(REQUIRES_NEW)`
    methods, so the test classes need no `QuarkusTransaction`.
  - `IntakeFlowTestBase` (`org.parasol.intake`, public with `protected` members so every intake test package can extend it: `createClaim`, `stubNewClaim`, `stubFollowUp`) and `ChatStubs.answerWhenAll`: a stub matches the
    last message on **two** texts, a phrase from the agent's prompt and a per-test marker in the email, so each test
    stubs only its own email. A reply's correspondence carries the first email's marker too; the most recently
    registered matching stub wins.
  - **A reply's stubbed `answeredItems` matter:** the agent says which requested items a reply answers
    (`IncidentDetails.answeredItems`), and an item that isn't listed stays requested.
  - `SenderStateTests` (the per-sender queue as pure functions), `ClaimMatcherTests`, `IntakeJsonRoundTripTests`
    (`IntakeRun`, `IntakeState`, `ReviewDecided` through the Quarkus `ObjectMapper`) and the helper unit tests
    (`CorrespondenceText`, `SameCustomerRule`, `PolicyNumbers`, `InceptionDates`, `ClaimReference`, `MailLoopGuard`,
    `ConversationContext`) need no LLM.
  - `FlowConversationAdapterTests` (`ai.scoring.conversation.flow`, bare `%test` group) builds a one-task workflow through the injected
    `WorkflowApplication` and uses no intake type. **Its observations are static:** Flow keeps the first definition of a workflow, and
    with it the task body of the JUnit instance that built it. Checking a change to a `META-INF/services` file with `./mvnw test` needs
    a `clean` (or deleting the copy under `target/classes`): the resources plugin never removes a stale one.
  - `TestSpans` (`org.parasol.intake`, test) is a `SpanExporter` CDI bean (Quarkus registers it on its own) with capture off by default, with
    lookups by run, trace and conversation id. `IntakeFlowTestBase` starts a fresh capture before each test and stops/clears it in teardown,
    even if cleanup fails; standalone consumers manage that lifecycle too. Appends and lifecycle changes share a monitor, without copy-on-write
    accumulation or a size cap that could hide evidence. `TestSpansTests` covers that lifecycle and concurrent export/stop.
    `%test` exports spans every 100 ms so a run's spans show up soon after it ends. Tracing assertions use a bounded SDK
    force-flush and per-run expected workflow/mail/AI/JDBC families rather than a fixed settle delay; setup also flushes already-ended
    spans before capture starts. A flush does not end active work or guarantee that unrelated asynchronous work can never finish later.
    `IntakeSpanPropagationTests`, `IntakeTracingTests`, `IntakeMetricsTests` and `AgentMonitorConfigurerTests` (`org.parasol.intake.observability`) cover task 11.
    `IntakeMetricsTests` also asserts the exact delta of each task 11b meter, a rollback for every `AFTER_SUCCESS` observer and the tag schema of every `claim.intake.*` meter; `InboxDepthMonitorTests`
    (`org.parasol.intake.mailbox`) is a plain unit test, and `ClaimsMailboxTests` pins that the received date survives the move to the processing folder.
    `IntakeLangfuseDeliveryTests` adds real Langfuse Dev Services ingestion coverage: first email, follow-up and review decision,
    exact exported workflow/task observation IDs, AGENT/CHAIN types, and one session across two traces and separate exports. It shares
    `LangfuseExportTestProfile` (its own `QuarkusTestProfile`, on top of `%test`'s stubbing) with `LangfuseSessionScoringServiceTests`: the build-time Langfuse
    exporter with `AI_ONLY`, LGTM disabled. Session scoring and initialization are on for the other test; the intake never ends a
    chat scope, so they don't touch its runs. WireMock stubs only model responses. At shutdown this profile can log
    `Failed to export metrics` for `localhost:4318`. It enables the OTLP exporter with LGTM disabled, so there is
    no local metrics receiver. Check [metric delivery in dev mode](#observability) separately.
- **Intake reply tests** (`org.parasol.intake.reply`): `IntakeTemplatesTests` renders both variants of every template
  without sending (the HTML through jsoup's visible text, so both get the same assertions): greetings, missing items,
  attachment notes, HTML escaping, and the no-leak checks against every seeded claim. `IntakeReplySenderTests` sends
  through GreenMail and checks the subject and headers, the generated `Message-ID`, and that a claim reply is recorded (and one without a claim isn't).
  `IntakeReplySenderFailureTests` also checks a failed send records nothing and a recording failure doesn't fail the send. `CustomerNameTests` is a plain unit test.
- **Intake agent tests** (`org.parasol.intake.agent` and its sub-packages): plain unit tests for `findMissingItems`, the
  guardrails, the `@Output` method, the router's conditions (`EmailRouterTests`: exactly one is true for every matched
  status × email type), `UnmatchedEmailAgent`, `ClaimStatusTools` and `ClaimResolution.limitToOfferedClaims`.
  `ClaimExtractionValueRoundTripTests` and `IntakeOutcomeRoundTripTests` (`org.parasol.intake.model`) round-trip the
  records through the Quarkus `ObjectMapper` (what Flow persists with); `IntakeOutcomeTests` checks `@JsonSubTypes`
  lists every permitted `IntakeOutcome` variant. `ClaimExtractionWorkflowTests`,
  `ClaimsMailboxAgentTests`, `FailedAgenticSystemTests` and `ClaimResolverTests` run the real agents against WireMock:
  - they share the bare `%test` group (one app boot) and the `ChatStubs` helper;
  - stubs match on the **last** message (`matchingJsonPath("$.messages[-1:].content", ...)`), so a reprompt or a tool
    result gets its own stub;
  - `%test` pins `claim-intake`'s provider to `openai` and its `model-name` to `claim-intake-model`, so the WireMock
    stubs are hit under every CI profile, and an agent on the wrong model shows up;
  - parallelism is checked from WireMock's own timings (every request arrives before the first is answered), not from
    wall-clock time.
  - the prompts' enum lists come from the enums through `@TemplateExtension`s in the prompt's own package: the
    incident-details prompt's categories (`{extraction:claimCategories}`, `NAME: description` from
    `ClaimCategory.description()`) and the classifier's types (`{triage:emailTypes}`, from `EmailType.description()`);
    tests check the rendered list. Domain enums carry no Qute annotation.
  - **Don't rely on LangChain4j appending an enum's `@Description`s, and don't read them by reflection (native).** Enum descriptions are plain fields (`ClaimCategory`, `EmailType`). Only the OpenAI-style `EnumOutputParser` does; the Ollama
    provider sends the return type as a JSON schema with the constant names alone, so under `-Pollama` the classifier saw no
    descriptions ([#302](https://github.com/edeandrea/non-deterministic-no-problem/issues/302)). An enum the model must choose
    between is described in the prompt. `ClaimResolution`'s `kind` description (a record field) is still left to LangChain4j; whether
    it reaches the Ollama schema is unverified.
  - `IncidentDetails` treats a blank string or the literal `"null"` (any case) as absent for every string field, in its compact
    constructor: `qwen3:4b` writes `"null"` for what the email doesn't say, which used to reprompt on the time and pass as a policy
    number or location.
- **Agentic gotchas** (Quarkus LangChain4j 2.0.0, LangChain4j Agentic 1.25.0-beta35, Flow 2.0.0-CR1).
  See the [task 04 results](.tasks/gh326-quarkus4-follow-ups/PLAN.md#task-04--agentic-verification) for the
  WireMock requests and the experiments behind these rules.
  - **Keep both model names on each LLM agent.** `AgenticProcessor.extractModelName` reads
    `@ModelName("claim-intake")` on the `@Agent` method. Moving it to the interface selects the default model.
    Independently, core's `AiServicesProcessor.chatModelName` reads `@RegisterAiService(modelName = "claim-intake")`
    for service registration. Omitting that attribute requests the default bean even when the agent calls the
    named model. Either change fails augmentation under `-Pollama` because the default provider is ambiguous
    between `ollama` and `openai`. The plain `ClaimResolver` needs only the registration name.
  - **Root inputs** are user-provided keys. `AgenticProcessor.outputKeyItems` marks root parameters directly and
    also checks CDI injection points for agents used independently as well as nested. `AgentStep` injects
    `ClaimsMailboxAgent` to call it. A root no longer needs an injection point just to pass output-key validation.
  - **Keep the three extraction agents `@Dependent`.** Quarkus builds separate workflows for direct and nested
    extraction but shares application-scoped leaf agents. Each leaf inherits its parent's listeners. Sharing
    a leaf lets the mailbox monitor receive direct calls whose parent it never saw, causing
    `No ongoing parent invocation found`. Flow still propagates spans in beta35, so span assertions alone
    miss this. `IntakeArchTests` checks the scope. The statelessness settings on `@RegisterAiService` still apply.
  - **Sentiment reassessment** calls `ClaimSentimentAgent` directly from `ClaimSentimentReassessor`. This
    triggers the standalone agent warning in the review tests. A reviewer can regenerate sentiment without
    rerunning classification or extraction.
  - **Required inputs** with no value or default raise `MissingArgumentException`. Pass `MatchedClaim.none()`
    and `IncidentDetails.empty()` for a new claim. For pending claims, `ClaimFields.extractedSoFar` derives
    `incidentDescribed` from the requested items because the summary is never blank. The router's `@Output`
    reads the selected branch from `AgenticScope` because the other branches supply no outputs.
  - **Status lookups** use the claim already matched in code. The root's `@BeforeCall`,
    `scopeStatusToolToMatchedClaim`, writes `ClaimStatusTools.scopedTo(matchedClaim)` into the execution context.
    `AgentUtil.agentInvocationArguments` supplies that value to `ClaimFollowUpAgent.answerClaimEmail` by position.
    Quarkus skips `InvocationParameters` in output-key validation and excludes it from template variables.
    The root needs no extra parameter (quarkiverse/quarkus-langchain4j#2950, #2951). The model calls
    `findClaimStatus` with `{}` and sees the matched number and status in the tool result.
  - **The root owns error recovery.** The build warning about the nested `@ErrorHandler` is expected.
    Direct extraction installs `ClaimExtractionWorkflow`'s handler. Nested extraction shares the root's scope,
    so `ClaimsMailboxAgent` must delegate explicitly to the same fallback. Without that delegation an invalid
    date that survives all reprompts fails the nested call. Malformed JSON still fails either way.
  - **Failed runs** used to strand generated workflows and workers in Flow 1.2.0.
    [Flow #1095](https://github.com/quarkiverse/quarkus-flow/pull/1095) addressed this in 1.3.0.
    On 2.0.0-CR1, `FailedAgenticSystemTests` checks for new persisted runs and threads still in
    `AgenticFlow.executeAgent`. `IntakeSpanPropagationTests` checks conversation isolation and an ended
    error span with its own exception at each generated workflow level.
  - **Flow input validation** remains disabled application-wide (`quarkus.flow.validation.input.enabled=false`).
    The original schema issues involved
    [missing or nullable inputs](https://github.com/quarkiverse/quarkus-flow/issues/1111) and
    [enum labels](https://github.com/quarkiverse/quarkus-flow/issues/1180). With validation enabled on
    2.0.0-CR1, both agent suites passed with the existing `@JsonValue` labels. Check the other workflows
    separately before removing the global override.
- **Claim image tests:** `ClaimImageTests` (entity, `@TestTransaction`; plus the email link), `ClaimImageResourceTests` (REST and Problem
  Details), `ClaimCorrespondenceResourceTests` (the transcript endpoint), `ClaimMapperTests` (the mapper called directly on hand-built entities in a `@QuarkusTest`, nothing persisted), `ClaimImageContentTypeTests` (allow-list, no Quarkus), `ClaimImageSeederTests` and the Playwright
  `ClaimImagesPageTests`.
  - Fixtures that the endpoints must see are committed with `QuarkusTransaction.requiringNew()` and removed with
    `Claim.deleteById` (cascades to images). `@TestTransaction` doesn't work for these: REST Assured calls the endpoint
    over HTTP, on another thread with its own transaction, so it can't see the test's uncommitted rows (verified: a
    claim persisted and flushed in a `@TestTransaction` is a `404` to the endpoint). `@TestTransaction` is fine for
    tests that only call the model directly (`ClaimImageTests`, `ClaimTests`).
  - Seeder tests that insert or delete images do it on a claim of their own, never on the seeded claims that other
    classes (e.g. `ClaimImagesPageTests`) rely on.
  - **REST tests compare responses as the DTO / `ProblemDetail` records** (`.as(...)` / `getObject(...)` then
    `isEqualTo`), not as `Map`s. A record round-trip can't see the wire format, since the same `@JsonNaming` serializes
    and deserializes, so each class keeps small JSON-level tests for that: the exact key set (`jsonFieldNames`,
    `metadataJsonFieldNames`), the category label and an omitted null `incident_time`.
  - Call Panache statics through a lambda in `assertThatThrownBy(() -> ClaimImage.flush())`: a method reference
    (`ClaimImage::flush`; `PanacheMethodReferenceArchTests` fails the build for one, in main and test code) bypasses Panache's enhancement and throws "did you forget to annotate your entity with
    @Entity?".
- **`ClaimReviewResourceTests`** carries the same raw-JSON wire-shape guard as the other REST DTOs: `jsonFieldNames`
  (the full `ClaimReviewState` key set, including `requested_items` only when non-empty — it's omitted under
  `non-empty` inclusion for an open review with nothing requested, same as every other empty collection) and the
  `MissingItem` values on the wire, asserted as the `@JsonValue` labels rather than the enum constant names.
  `sentimentIsAssessedAgainAndStoredWithoutTouchingTheReview` carries the equivalent one-key check for
  `SentimentAssessment`.
- **`quarkus.rest.jackson.optimization.enable-reflection-free-serializers` is on** (correctly spelled;
  [#290](https://github.com/edeandrea/non-deterministic-no-problem/issues/290) fixed a typo that had silently kept it
  off: the declared key is `…-serializers`, not `…-serialization`). `GeneratedSerializersRegister` registers
  application-wide via `ObjectMapperCustomizer`, but generation is seeded only from JAX-RS return types and
  POST/PUT/PATCH parameter types — **no record ever gets a generated deserializer** in this Quarkus version
  (`JacksonDeserializerFactory.shouldGenerateCodeFor` additionally requires `ClassInfo.hasNoArgsConstructor()`, which
  a record never has), so every REST input DTO here (all of them are records) keeps deserializing through reflective
  Jackson regardless of this flag. **`ProblemDetail` is also out of scope**, for a different reason: every mapper
  returns `Response` with the entity typed only at runtime, so there is no static return type to generate a
  serializer from, and `application/problem+json` stays on reflective Jackson too.

## Conventions

Beyond the global Java/Quarkus style rules in `CODE_STANDARDS.md`, this repo specifically uses:

- **Tabs for indentation**, tab width 2, max line length 180 (see `.editorconfig`). Note
  `insert_final_newline = false`.
- **US English** everywhere: code, comments, docs, task files and commit messages ("canceled", "behavior",
  "labeled", "serialize", "organize", "color"). Identifiers from libraries keep their own spelling (e.g. Flow's
  `WorkflowStatus.CANCELLED`).
- **Logging:** always the simplified `io.quarkus.logging.Log` static methods (`Log.debugf`, `Log.warnf`), in beans and plain classes alike (Quarkus generates the
  `private static final Logger` field at build time, in any application class): never a `Logger` field. The one exception is `ai.scoring.conversation.ConversationEvents`,
  which keeps a JBoss `Logger` because the conversation core may not reference `io.quarkus`. No `System.out`/`err`, `printStackTrace`, `java.util.logging`, SLF4J, Lombok or
  legacy date types (`java.util.Date`, `Calendar`, `SimpleDateFormat`, `java.sql.Date`/`Timestamp`; `MimeMessageParser` adapts Jakarta Mail's `Date`). These conventions, plus package-private
  `@Path` classes with public endpoint methods, no `@Inject` fields (bar `NotificationService`) and no `ManagedExecutor`, are enforced by `CodingConventionArchTests`
  (`org.parasol.architecture`); each exemption is a named constant there. The same class holds that `QuarkusTransaction` is used only by `NotificationService`, `IntakeCompleteToolInputGuardrail` and `DevClaimEmailSeeder`, and that no checked exception type is declared. `RestAndPersistenceArchTests` holds that `@Entity` classes live in a `..model..` package, no endpoint takes or returns an entity (type arguments included) and `@Path` classes are `*Resource`s in a `..rest..` package.
- `@ConfigMapping` interfaces with `@WithDefault` — not `@ConfigProperty` fields.
- Constructor injection in `ai.scoring`; `org.parasol.notification.service.NotificationService` still uses `@Inject`
  fields (legacy — prefer constructor injection for new code).
- Hand-written fluent builders (e.g. `DriftDetectionException.builder()`), records for value types.
- **An exception that only exists to be mapped to a response computes no stack trace** (`super(message, null, false,
  false)`; an `IllegalArgumentException` subclass has no such constructor, so it overrides `fillInStackTrace()` to return
  `this`). RESTEasy Reactive neither logs nor shows a mapped exception's trace, so building one is waste. That covers the
  claim not-found, unknown category and unsupported content type exceptions and the review exceptions. One that wraps a
  failure someone needs to see (`SentimentAssessmentFailedException` keeps its cause; `ClaimSentimentReassessor` logs it)
  or faults a Flow run (`MailboxException`, `IntakeEmailMissingException`) keeps a trace.
- **Type names are nouns for what the type is, not activities** (no `Threading`, `Filing`, `Recovery`): a bean is named for
  its role (`…Sender`, `…Handler`, `…Recoverer`, `…Guard`), a value for what it holds (`ThreadingHeaders`), a CDI event in the
  past tense (`ReviewDecided`, `EmailRequeued`). In the intake workflow, a bean that is the body of one Flow task is a
  `…Step` (`PolicyCheckStep`, `FileEmailStep`), of several tasks `…Steps` (`ReplySteps`, `ReviewDecisionSteps`). A value that
  only picks the next branch is an enum, not a `boolean` (`AfterDecision`).
- **Moving a class to another package is safe; renaming an AI service interface or method is not.**
  Langfuse dataset names are the AI service span name, `langchain4j.aiservices.<SimpleClassName>.<method>`.
  Quarkus LangChain4j uses the simple interface name, `AiServiceDatasetSpanProcessor` and `ConversationExchange`
  copy the span name, and `DriftDetectionOutputGuardrail` rebuilds it from the simple name. A rename
  orphans the recorded datasets, and drift detection then passes silently.
- **JAX-RS resource classes are package-private, their endpoint methods stay `public`.** Quarkus REST serves a 404 for every endpoint
  whose method isn't public (tried on `ClaimReviewResource`: all 17 `ClaimReviewResourceTests` failed), but the class itself needn't be.
  Exception-mapper methods can be package-private.
- `Optional` chains over null checks and guard-clause early returns.
- **No `ManagedExecutor`:** background and blocking work goes on the `@VirtualThreads ExecutorService` (`ClaimsInboxWatcher`, `ClaimIntakeDispatcher`, `IntakeFailureListener`, `ReviewReclaimer`).
- **A stateless `@RegisterAiService` called outside an HTTP request is `@ApplicationScoped`** (`ClaimResolver`): AI services default to `@RequestScoped`, and a Flow step on a plain thread has no request context (`ContextNotActiveException`).

## Gotchas

- **Older revisions of this file described a two-module layout** (`parasol-app/` + `ai-scorer/`)
  communicating over a REST contract in `openapi/ai-interactions.yml`, with an
  `InteractionPublisher`/`InteractionScorer` pipeline and a `RESCORE` interaction mode. **None of
  that exists any more** — it collapsed into this single app scoring against Langfuse in-process,
  and `InteractionMode` is now `NORMAL`/`DRIFT_DETECTION`. Do not reintroduce references to it.
- **Tiers 2 and 3 are mutually exclusive in practice.** `%drift` is the only profile that sets
  `aiscoring.interaction-mode: drift-detection`, and it declares `langfuse-ocp` as its
  parent profile — which sets `score-session: false` and disables the OTLP exporter. So whenever
  tier 3 is armed, tier-2 session scoring is off; only tiers 1 and 3 are live under `%drift`.
- **Use the Langfuse operations layer (`LangfuseOperations`)** (`createIfAbsent`, `upsert`, `findByName`/`findByProvider`, `matching`,
  `streamAll`) wherever it exists — it replaced the hand-rolled lookup-then-create helpers and
  pagination loops this app used to carry. The residual gaps that still force `langfuse.api()`:
  - **No `update` on any domain except annotation queue items.** That is precisely why
    `LangfuseEvaluationInitializer.updateEvaluatorModel` stays on
    `api().evaluators().evaluatorsUpdate(...)` — it is not an oversight waiting to be tidied up.
  - **Traces and sessions are not covered, deliberately.** They remain reachable only via `api()`.
    Per the Langfuse upstream documentation these endpoints are deprecated, with a Langfuse Cloud
    removal date of 16 November 2026 — that date is not asserted anywhere in the extension sources,
    so treat it as an upstream claim to re-check rather than a verified project fact.
  - **`/api/public/unstable/` endpoints (dashboards, dashboard widgets) are excluded** as a
    standing project rule.
- **Log Langfuse failures with `LangfuseApiException.getStatusCode()`/`getServerMessage()`, not
  `getMessage()`** — `getMessage()` carries the entire raw JSON response body behind a
  `Langfuse API error (404): ` prefix. The broad trailing `catch (Exception)` blocks in
  `LangfuseEvaluationInitializer` are intentional: they run inside `onStartup(@Observes StartupEvent)`,
  where an escaping exception aborts application boot.
- **A Langfuse `412` on evaluator creation is a failed provider call, not a bad payload.** Langfuse
  test-calls the evaluator's LLM connection before it will save it, and answers
  `412 EvaluatorConfigurationError` ("The LLM provider could not complete the model request during
  evaluator validation") when that call fails. **It never passes the provider's own error through** —
  not in the response body, and not in the `langfuse-web` container log either, which carries only the
  `EvaluatorConfigurationError` stack. So the cause has to be found by calling the provider directly;
  `LangfuseEvaluationInitializer.logEvaluatorValidationHint` logs the suspects and the `generateContent`
  curl that settles it. Seen in the wild as a Gemini project over its **monthly spend cap**
  (`429 RESOURCE_EXHAUSTED`, https://ai.studio/spend) — note that `upsert`ing the `google-ai-studio`
  LLM connection *succeeds* regardless, because Langfuse does not validate the key at that point, so a
  present, correct-looking connection proves nothing. Don't read a 412 as a reason to change the
  configured model.
- **The observation `fields` parameter is unvalidated free-form text** — an unknown field group is
  silently ignored, not rejected with a 400 — which is how the earlier `meta` typo survived so long
  (the group is spelled `metadata`). `LangfuseSessionScoringService.fetchSessionObservations`
  requests `"core,basic,io,metadata"`, which is exactly what the code consumes: `core`/`basic` carry
  `startTime` and `parentObservationId` (`isCompleteExchange`, `ConversationExchange.hierarchyOf`),
  `io` carries input/output (`isCompleteExchange`, `ConversationExchange.from`), and `metadata`
  feeds steps 1-2 of `ConversationExchange.resolveDatasetName`, which read
  `observation.getMetadata()` and fall back to the span-name-based step 3 when metadata is absent.
  Note `io` does **not** include metadata — that is the separate `metadata` group.
- Langfuse online evaluators historically had to be created by hand in the UI; this repo creates
  them via the Langfuse API in `LangfuseEvaluationInitializer`. Langfuse's own `LANGFUSE_INIT_*`
  env vars do **not** cover evaluators.
- Session scoring is inherently racy against Langfuse's async ingest. The wait/poll knobs live
  under `aiscoring.langfuse.evaluation.session` (`otel-flush-wait-time`,
  `observation-poll-interval`, `observation-max-wait-time`, `dataset-creation-max-wait-time`).
  If session scores go missing, tune
  these before suspecting the scorer.
- **Never set `claim_number` on a claim that gets persisted: not in Java, SQL or seeds.** The only exceptions
  are tests that deliberately exercise the constraint and clean up after themselves (see `ClaimTests`);
  unpersisted fixtures such as the `PanacheMock` claim in `ClaimResourceTests` are fine.
  - A value set on a new `Claim` is ignored.
  - Changing it on a managed claim fails the whole flush (`HibernateException: An immutable natural
    identifier … was altered`), so other changes in that transaction are lost too.
  - In raw SQL, an explicit `NULL` violates NOT NULL (it isn't "use the default"), and a hand-picked value
    can collide with a future `nextval`. Omit the column or write `DEFAULT`.
- **Claim numbers have gaps and depend on insert order.** A rolled-back insert still uses up its `nextval`,
  and tests advance the sequence too.
  - Tests must assert only the format, uniqueness, or the 1009 step between two claims they created
    themselves, never an absolute number.
  - Tests must delete or roll back the claims they create. `ClaimsListPageTests` expects exactly six.
  - Reordering or inserting seed rows renumbers the later seeds, so look claim numbers up instead of
    hard-coding them.
- **The number exists only after the insert is flushed.** `persist()` defers the insert, because Panache ids
  come from a pooled sequence. Use `persistAndFlush()` when the number is needed in the same transaction.
- **`ClaimImageSeeder` runs on every start and re-inserts any missing configured image.**
  - The database now outlives a boot, so a second boot against it inserts nothing ("Processed 12 seed claim images: 0 inserted,
    12 already present, …"); only a fresh database (every test boot, a new Dev Services container) inserts all 12. `seed` takes a
    transaction-scoped Postgres advisory lock first, so application instances booting together insert each image once. A unique constraint on
    `(claim_id, kind, file_name)` would do that too, but the intake legitimately stores two attachments of the same name.
    `ClaimImageSeederTests` covers it by calling `seed` directly.
  - **It matches the sample claims by their explicit ids in `V2__seed_claims.sql`** (claim numbers are generated, so they can't
    be listed). Keep `SEED_IMAGES` aligned if the seed claims change.
  - **Seed data never fails startup.** An image whose claim doesn't exist, or whose resource file is missing,
    unreadable or empty, is logged (WARN, with the reason) and skipped, and the rest are still seeded. A file is read
    only when it's about to be inserted.
  - `seed` does the work and returns the count of each outcome as a `SeedResult`; the `StartupEvent` observer logs it
    as one INFO summary. Tests assert the same `SeedResult`, which is how they check "already present" and "claim not
    found" (those leave nothing in the database).
  - Empty files are skipped before `store`: `ClaimImage.data` is `@NotEmpty`, and a violation at flush would roll
    back the whole run.
  - It runs in one transaction from a `StartupEvent` observer, so an unexpected database error still aborts boot.
- **The claim-number sequence can't be a `@SequenceGenerator`** (spike-verified on Hibernate 7.4.9).
  - **A lone class-level one takes over the `PanacheEntity` id.** This follows the JPA 3.2 default-generator rule:
    there's no `claims_seq`, and ids come from the claim-number sequence.
  - **With `PanacheEntityBase` and two generators,** the unused one is never created, so `CREATE TABLE` fails
    on the column default.
  - That's why `ClaimNumberGenerator` registers the sequence itself via `ExportableProducer`.
  - **`@ColumnDefault` can't move onto `@ClaimNumber`:** it's `@Target({FIELD, METHOD})`, and Hibernate reads
    it only directly from the field.
- **`lpad` would silently truncate claim numbers past 8 digits.** The sequence's `maxvalue 99999999` turns
  that into a `nextval: reached maximum value` error instead of wrong, colliding numbers. Don't drop it.
- **`Claim` inserts aren't JDBC-batched.** Hibernate disables batching for entities with insert-generated
  values. Claims arrive one at a time, so this doesn't matter.
- **`ClaimTests` logs two expected WARNs on success.** `ARJUNA012125` with a stack trace comes from
  `changingClaimNumberFailsTheFlush`, and `HHH000247` / `23505 duplicate key` from
  `duplicateClaimNumberIsRejected`. Neither is a failure.
- `NotificationService.sendEmail` deliberately moves the mailer onto `ForkJoinPool.commonPool()`
  with a 15s timeout — the reactive mailer blocks the calling (tool-execution) thread and deadlocks
  otherwise. Likewise `updateStatusIfFound` uses `QuarkusTransaction.joiningExisting()` because the
  tool runs inside the AI service's invocation context.
- The `langfuse-ocp` profile in `application.yml` contains a **committed Langfuse public and secret
  key** pointing at a demo OpenShift cluster. There is a `.gitleaks.toml` at the root. Do not copy
  this pattern for new credentials.
- **Two different score scales meet in `DriftDetectionOutputGuardrail`.**
  `aiscoring.threshold` defaults to `0.75` (a 0–1 fraction), but `EvaluationReport.score()`
  is `100.0 * passed / total` — a **pass-rate percentage**, not an average of the judge's
  confidence. The guardrail divides by `100.0` to reconcile them. Consequently the per-sample
  `EvaluatorResult.score()` returned by `EvaluatorAgent` never reaches the threshold comparison
  directly; only its boolean `verdict` (via `EvaluationResult.passed()`) moves the needle.
- **Where the email is decides what its sender hears** (`IntakeFailureHandler.handle`, task 14). The flow files an email only
  after it has replied about it — every branch is `reply → file` — so an email that has left the `Processing` folder has
  already been answered. A run that faults after that point (a faulted review wait, a failed decision) therefore moves no
  email, sends no `processingProblem` reply and fires no second `EmailHandled`: it only records `claim.intake.failures`.
  Replying would contradict the reply the customer already has. The `outcome` tag is the separate question of whether
  anything picked the claim up: `IntakeFailureListener` passes `recovered` when `ReviewRecoverer` handed the review to a new
  run (a `ReviewHandover` enum, not a boolean), `fatal` otherwise. Two questions, two inputs — don't collapse them.
- **The email intake workflow** (`ClaimIntakeFlow`, task 08 of #216):
  - **Flow's `tryCatch` only catches a `WorkflowException`**, never a plain Java exception from a function step, which just
    faults the run. `ReviewDecisionSteps` wraps a fault *before* its commit in a `WorkflowException` of type `DECISION_FAILED`, and
    the flow catches it with `catchType(DECISION_FAILED, …)`: the catch puts the claim back in review (`restoreReview`) and
    an `afterDecision` switch sends the same run back to `waitReview` (the `listen` registers a fresh consumer).
    A fault *after* the commit (the email can't be sent) only logs: the claim has moved on, and a retry would send twice.
  - **Block on the mailer only off the caller's thread.** The reactive mailer stalls until the SMTP server's own timeout (a
    `421` after 30 s from GreenMail) when it's blocked on a thread that carries a captured Vert.x context, which depends on
    where a run was started (a `ManagedExecutor` or Flow task thread). `IntakeReplySender` runs every send on
    a new virtual thread (`CompletableFuture.runAsync(send, Thread::startVirtualThread)`) for that reason; it has no
    captured Vert.x context. Text and templated replies both send through the `ReactiveMailer` and share one await,
    `quarkus.mailer.timeout` (forever when 0). It's not `ForkJoinPool.commonPool()` (as `NotificationService` still uses for a plain mail):
    a virtual thread inherits the caller's context class loader, a common pool thread has the JVM's system loader, which
    in dev mode isn't the Quarkus application loader, and a template's `{config:…}` lookup then fails with
    `ServiceConfigurationError: … QuarkusConfigFactory not a subtype of SmallRyeConfigFactory`. Tests don't reproduce it
    (their class loading is flat), so `IntakeReplySenderThreadTests` (a plain Mockito test) checks the cause instead: the
    sending thread is a virtual one carrying the caller's context class loader. It fails with `commonPool()`.
  - **Panache statics through a method reference throw** ("did you forget to annotate your entity"): use a lambda (`PanacheMethodReferenceArchTests` enforces it)
    (`id -> Claim.<Claim>findById(id)`), never `Claim::<Claim>findById`.
  - **The per-sender lock covers a woken review run.** `ClaimIntakeDispatcher` (also Flow's status listener) holds the sender
    while a run works. A waiting review run that wakes for its decision holds it again until it ends, so an email that a
    run handed back (`EmailRequeued`: its claim was being decided) waits for the decision steps. The wake-up is seen as a
    `WAITING → RUNNING` status change, with the `routeDecision` task start as a backstop; a requeued email that still finds
    its claim being decided is retried with a delay (250 ms, doubling, six times) and then takes the failure path.
    `ClaimIntakeFlow.isForThisRun` also requires the event's claim and run id to match, so a decision for another run is ignored.
  - **An email a dead instance left in `Processing` is recovered, never dropped as a duplicate or answered twice** (#284). The watcher hands each one over as `EmailReceived(email, isRecovery=true)` on its first connection after a start, and `ClaimIntakeDispatcher.recover` asks `ProcessingRecovery` how far its run got, from the app's own tables only (never Flow's): no `ClaimCorrespondence` row → the normal `submit`; a row with no claim, or a status question that only linked → run again from the start, bypassing the duplicate check; a claim it created or merged into (`createdClaim` / `mergedIntoClaim`) and no `OUTBOUND` row whose `in_reply_to` is its `Message-ID` → an `IntakeRun.resumesReply` run (`Disposition.RESUME_REPLY`: `routeMatch` → `reply` → `file` → `awaitReview` if the claim is `Pending Review`; `ClaimMatchingSteps` rebuilds the `IntakeState` from the claim, with a placeholder outcome of the right kind, and `ProcessingRecovery.adoptReview` makes the resumed run the claim's review run before it starts); such a row *with* an `OUTBOUND` reply → only filed, and counted once. `ReviewReclaimer` skips a claim whose latest inbound email is still in `Processing`, so it and the resumed run never both take a review; after filing an answered email the dispatcher sweeps `reclaim()` for a claim that waits for review. `ReplyRecorder` records `in_reply_to` (`V4`; not in the API DTOs). **Residual gap, accepted:** an application instance that dies between the SMTP send and `ReplyRecorder`'s commit (or whose recording failed with only a WARN) leaves no `OUTBOUND` row, so the customer gets that reply twice.
  - **A claim's review always has a live run.** A run that faults while it owns a review (as `reviewRunId` or `decidingRunId`)
    is replaced by `ReviewRecoverer`: a new run with `IntakeRun.resumesReview` goes straight to `waitReview`, and is set as the
    review run before it starts. Restoring `reviewRunId` alone would point at a dead run.
    A run that's **gone** (the application restarted: the database survives it) is replaced the same way by
    `ReviewReclaimer` on startup (`ReviewRecoverer.reclaim`): every `Pending Review` claim whose `reviewRunId`/`decidingRunId` names a run
    not `RUNNING`/`WAITING` in this instance gets a new run, built from the claim itself (its latest inbound `Message-ID`, its address, its
    conversation id), since the old run's input isn't available. A decision already claimed for the old run (`decidingRunId`) is not kept, since it lived in memory: the review goes back to open for the new run
    (`reviewRunId`, `decidingRunId` cleared) and the reviewer decides again.
    `quarkus.flow.persistence.auto-restore` is `false`: Flow's restore would replay a run from its first incomplete task on every application
    instance. The dead run's rows stay in Flow's tables (the app never writes to them) and are inert. Counted by `claim.intake.reviews.reclaimed`.
    A reclaimed run has no dispatcher sender slot, which is safe: `markWorking`/`releaseRun` look the run up by `Optional`.
  - **Never set `Claim.version` or any intake column on `Claim`:** they don't exist. Use `ClaimIntakeState`.
  - **Prefer `@Transactional` to `QuarkusTransaction`** (review decision). Where a step must not hold a transaction across an
    LLM, IMAP or SMTP call, the transactional part is its own non-private method annotated
    `@Transactional(TxType.REQUIRES_NEW)` and called from the step: Quarkus intercepts self-invocation of non-private methods
    (so the annotation applies), and a private method or a private record in its signature would break the generated
    subclass. `InterceptedMethodArchTests` (app-wide) fails the build for a `private`, `final` or `static` method carrying any interceptor binding
    (`@Transactional`, `@MailClientSpan`, a future one) or `@WithSpan`, so the "Non-private and non-final…" comments are explanation, not the guard. `@Scheduled` isn't
    covered: it isn't an interceptor, and Quarkus already rejects a private one at build time.
    `CorrespondenceRecorder`, `SupersedeStep` and `ReviewDecisionSteps` catch the exception from such a call.
  - **Every intake reply carries a `Message-ID` that `IntakeReplySender` generates** (`<UUID@domain of parasol.intake.address>`; Vert.x's
    mail encoder applies user headers last, so it replaces the mailer's). The two overloads with a claim number record the reply through
    `ReplyRecorder` (`REQUIRES_NEW`) **after** the send succeeded; a failed recording only logs a WARN, since faulting the step would
    answer the customer twice. Matching doesn't depend on it: `ClaimMatcher` reads the `[CLM…]` subject prefix first, the `References`
    chain names the customer's own recorded email, and a sender's next email isn't matched until the run that sent the reply has ended.
    A template reply's recorded text is the `text/plain` part the template rendered into the `Mail` it sent (`Mail.getText()` after the send;
    `MailTemplateInstance.mail(Mail)` fills that instance), not a second rendering. `parasol.intake.address` is validated as a bare address
    (`@NotBlank @Email`), since the `Message-ID` domain is everything after its `@`. `ReplySent` is published inside `deliver`'s span.
  - **Don't pass `Optional` to `IntakeReplySender`:** use `ThreadingHeaders` (`of(email)`, `replyingTo(id)`, `none()`) and the overload
    with or without a `String claimNumber`. The overload without one is for replies that mustn't disclose a claim.
- **The six intake agents' statelessness opt-outs are load-bearing, not decorative.**
  `EmailClassifierAgent`, `ClaimFollowUpAgent`, `ClaimResolver`, `ClaimSummaryAgent`,
  `ClaimSentimentAgent` and `IncidentDetailsAgent` all carry `@RegisterAiService(retrievalAugmentor =
  NoRetrievalAugmentorSupplier.class, chatMemoryProviderSupplier = NoChatMemoryProviderSupplier.class)`.
  This is deliberate (`docs/design/email-claim-intake.md` → Architecture: "They're stateless"): the
  workflow passes the claim's whole history in on every run, so an agent carrying its own memory or
  retrieval would see stale or duplicated context. **A seventh intake agent that omits either
  annotation gets the default behavior silently** (`IntakeArchTests.EVERY_INTAKE_AI_SERVICE_IS_STATELESS` now fails the build for it) — the shared `"default"` chat memory (so it leaks
  context across unrelated claims and senders) and/or the policy-PDF Easy RAG retriever (irrelevant to
  claim email) — with no build error and no failing test to catch it. Copy both annotations onto any
  new intake `@RegisterAiService`.
- **Two more quarkus-flow gotchas, beyond the ones already covered above:**
  - **Every terminal `switch` branch needs an explicit `.then(FlowDirectiveEnum.END)`** — Flow doesn't
    infer "this branch ends the workflow" on its own. `ClaimIntakeFlow`'s three `switchWhenOrElse` calls
    all pass it as the else-branch directive.
  - **Pass ids through workflow/task data, not payloads** (enforced for `intake.model`'s run data by `IntakeArchTests.RUN_DATA_IS_JSON_SAFE`: no `Optional`, `byte[]`, `InputStream` or entity field, `ClaimIntakeState` excepted). `IntakeRun` and `IntakeState` carry claim,
    email and run ids, never photo bytes or the raw email — Flow persists every step's data to
    PostgreSQL, so a payload-carrying step bloats the run's row on every transition. `IntakeEmailReader`
    re-reads the email from the processing folder by id instead.
  - **`quarkus.application.name` is part of Flow's table primary keys.** Renaming the application (the
    `application.yml` comment at `quarkus.application.name` says this too) orphans every waiting intake
    run — the renamed app can no longer find its own in-flight `Pending Review` claims in Flow's tables.
- **The database survives restarts** (#284, replacing the old drop-and-create). GreenMail is still in memory, so on a GreenMail
  restart every mailbox, and any email in `Processing`, is lost; the claims and Flow's runs are kept. After an application restart a
  waiting review gets a new run (`ReviewReclaimer`) and an email left in `Processing` is recovered (`ProcessingRecovery`); a decision that was
  in flight is not kept. A local database that applied the branch's earlier migration numbers (`V4`/`V5`) must be recreated once.
- **The intake only works correctly with one replica, on purpose** (user decision, #284): a demo doesn't need more, and a production system would
  more likely put a message broker in front of it. Nothing enforces it beyond the OpenShift extension's own default
  (`quarkus.openshift.replicas: 1`, pinned and commented in `%openshift` in `application.yml`). Four mechanisms assume a single instance:
  - `ReviewDecisionPublisher.publish` → Flow's in-memory `eventPublishers()`: a decision `POST`ed to the
    replica that isn't hosting the waiting run is a `409` (`ClaimReviewService` checks the run is `WAITING` in its own instance), never delivered.
  - `SupersedeStep`'s `…definition().activeInstance(oldRunId)` is an in-JVM lookup, so a reply on
    replica B can't cancel a run waiting on replica A; `cancel` returns `false` and the step only logs at
    debug.
  - `ClaimIntakeDispatcher`'s three `ConcurrentHashMap`s (the per-sender queues) and its
    `WorkflowExecutionListener` registration are both per-JVM, so each replica orders only the emails it
    sees — the documented per-sender ordering breaks across replicas.
  - `ClaimsInboxWatcher` + `ClaimsMailbox`'s process-local `ReentrantReadWriteLock`: two replicas both
    IDLE the same INBOX and race to move the same message.

  Lifting it would take a leader (a Kubernetes Lease) so one instance watches the inbox and hosts every run, plus a way to get a decision to that
  instance (a database outbox or a message broker). A Lease election and a database signal table were built on the #284 branch and removed again as
  too much for a demo.

  Already safe across replicas: the `ClaimCorrespondence.messageId` database unique constraint, optimistic
  locking on `ClaimIntakeState`, and Flow's own DB-backed run persistence (`quarkus-flow-jpa`). See
  [#284](https://github.com/edeandrea/non-deterministic-no-problem/issues/284), and `docs/email-claim-intake-demo.md` / README → *Single replica* for
  the demo-facing version of this list.
