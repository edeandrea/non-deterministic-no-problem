# Design: email claim intake

Status: accepted and implemented ([#216](https://github.com/edeandrea/non-deterministic-no-problem/issues/216)).
Revised after the quarkus-flow spike: the intake is now one [quarkus-flow](https://docs.quarkiverse.io/quarkus-flow/dev/)
workflow, and the agents are one of its steps. This replaces the agentic human-in-the-loop design merged in
[#220](https://github.com/edeandrea/non-deterministic-no-problem/pull/220).

## Goal

Customers open a claim by emailing `claims@parasol.com`. The **intake system** classifies each email,
extracts the details, asks the **customer** for anything missing and updates the claim as replies
arrive. A **claims processor** then does one last completeness look-over (not an approval).
The existing chat ([`ClaimService`](../../src/main/java/org/parasol/chat/ai/ClaimService.java)), [`NotificationService`](../../src/main/java/org/parasol/notification/service/NotificationService.java) and [`GenerateEmailService`](../../src/main/java/org/parasol/notification/ai/GenerateEmailService.java) behave as today.
They share the email sign-off with the new templates, and the chat's conversation handling moves onto the
new conversation package described under Observability, with no behavior change. Out of scope: non-English email, several
incidents in one email, and drift detection for the new agents.

The prerequisites were [#212](https://github.com/edeandrea/non-deterministic-no-problem/issues/212) (dependency upgrades), [#213](https://github.com/edeandrea/non-deterministic-no-problem/issues/213) (claim data model), [#214](https://github.com/edeandrea/non-deterministic-no-problem/issues/214) (claim images) and [#215](https://github.com/edeandrea/non-deterministic-no-problem/issues/215)
(GreenMail and Roundcube), all merged before implementation started. Implementation progress was tracked task by task in
[`.tasks/05-gh216-agentic-email-intake/PLAN.md`](../../.tasks/05-gh216-agentic-email-intake/PLAN.md); see its Task Plan for every
task's merged PR.

## Workflow

![Email claim intake workflow](claim-intake-workflow.png)

The diagram has four lanes: the customer, the intake system, the AI agents and the claims processor. The
shaded **AI Agents (100% LangChain4j)** lane holds only the steps a model runs: picking which pending claim an email is
about, classifying it, writing a status answer and extracting the details. Everything else, including the
routing between those steps, every check, every status change and every reply sent, is code in the intake
system's lane.

A claim is **pending** while it is `Pending Information` or `Pending Review`. Each email gets **one
workflow run**, and the steps below are that run's steps.

1. A watcher (IMAP IDLE) receives the email, moves it to a `processing` folder and hands it to the starter, which
   records its `Message-ID` and starts its run **without waiting for it**. Runs for different customers go in parallel. One
   customer's emails go in order: while their previous run is still working, the next email waits behind
   it.
2. Auto-replies, self-sent mail and duplicates (same `Message-ID`) are filed without a reply, and no run
   starts.
3. Code (not the LLM) matches the email to a claim: a claim number in the subject or body, then the
   reply headers. Only the claim's own email address may match it; anyone else gets the "no matching
   claim" reply, which gives no details and asks them to write from the claim's address or include
   the claim number. If nothing matched but the sender has pending claims, the run first asks an LLM
   whether the email is about one of them (checked in code against those claims only). If it is, the email
   is handled as a follow-up on that claim; if it's a new incident, as a new claim; if it can't tell, the
   customer gets a "which claim?" reply listing their pending claim numbers, and nothing changes. A reply
   to a `Pending Review` claim will **cancel** that claim's waiting run (step 6).
4. The agents classify the email as a new claim, a follow-up or not a claim. **The matched claim wins:**
   a matched email is a follow-up on that claim, whatever the label. Without a match the label decides;
   an unmatched "follow-up" gets the "no matching claim" reply, and nothing is created or changed.
5. A matched claim in any other status (e.g. `New`, `In Process`, `Processed`, `Denied`) gets a status
   answer. For a matched pending claim, or an unmatched new claim, the details are extracted over the
   whole correspondence: the summary (the only incident text, and what is stored), whether the correspondence says
   what happened, incident date, location and category (`Other` counts).
6. When the agents finish, the workflow applies the policy-number rule in code, before any claim is
   created or changed. If a new claim states a number that belongs to another customer, it sends a vague
   "policy inconsistency" reply and ends; no claim is created. Otherwise, if the claim was waiting for
   review, its waiting run is canceled now, just before the claim changes.
7. If anything is missing, the claim is `Pending Information` and the customer is asked for exactly
   those items. Each reply starts again at step 1.
8. When nothing is missing, the claim is `Pending Review`, the customer is told it's received and in
   final review, and the run **waits** for the claims processor without holding a thread. Flow keeps
   the waiting run in PostgreSQL. If the application restarts, it gives
   every `Pending Review` claim whose run is gone a new run that only waits (`ReviewReclaimer`), so a
   waiting review survives. A decision that was in flight for the old run is not kept: the review is open again for the new run.
9. The run files the email before it waits or ends. If any step fails, before or after the wait, a
   failure listener moves the email to a failed folder and the customer gets a "processing problem" reply.
10. Later, and separately, the claims processor decides on the claim detail page, which wakes the
    waiting run. **Ready** → `In Process` and a thank-you email. **Needs more information** (checking
    items) → `Pending Information` and an email listing exactly those items; the claim stays incomplete
    until the customer answers them, so an empty reply doesn't go straight back to review. Applying the
    decision makes no LLM call.

Every submission gets a reply (fixed templates, except the AI-written status answer), apart from
automatic mail (auto-replies, bounces and delivery reports, list or bulk mail), self-sent mail and duplicates — and apart from one case: a reviewer's decision that commits but whose
notification email can't then be sent. That isn't retried (the send has no idempotency key, so a retry would answer twice);
it's logged at ERROR and counted as `claim.intake.failures{stage=reply,outcome=recovered}`, and the customer gets nothing.
The same holds when a decision faults before its commit and the claim goes back into review. Replies about a claim carry an app-generated `Message-ID` and are recorded next to the
customer's emails, so the claim page's Documents tab shows the two-sided transcript, with each photo under the email that carried it. A reply and a decision arriving together are serialized by
optimistic locking on the claim's intake state (not on the claim itself): whichever commits first wins. A losing decision gets a 409; a losing
reply's email goes back in line behind the claim's run and is handled again under the claim's new status.

## Claim states

![Claim states set by the email intake](claim-intake-states.png)

| From | Trigger | To |
|---|---|---|
| (new) | New claim email with details missing | `Pending Information` |
| (new) | New claim email with every detail present | `Pending Review` |
| `Pending Information` | Customer reply, details still missing | `Pending Information` |
| `Pending Information` | Customer reply completes the details | `Pending Review` |
| `Pending Review` | Customer reply, details still complete: the waiting run is canceled and a new one waits | `Pending Review` |
| `Pending Review` | Customer reply leaves details missing: the waiting run is canceled | `Pending Information` |
| `Pending Review` | Claims processor: Needs more information | `Pending Information` |
| `Pending Review` | Claims processor: Ready | `In Process` |

Claims in any other status (e.g. `New`, `In Process`, `Processed`, `Denied`) only get a status answer
and are never updated. Intake never sets `New`.

## Architecture

![Email claim intake: workflow and agents](claim-intake-agents.png)

**The workflow.** [`ClaimIntakeFlow`](../../src/main/java/org/parasol/intake/workflow/ClaimIntakeFlow.java) is one quarkus-flow workflow, and its steps do the side effects
(apart from filing skipped mail and handling a failed run, which a failure listener does): cancel a superseded run, check the policy number, save the claim and photos, send the reply
([`IntakeReplySender`](../../src/main/java/org/parasol/intake/reply/IntakeReplySender.java), Qute templates), and file the email. For a complete claim, a `listen` step then
waits for a `REVIEW_DECIDED` event for that claim, and a `switch` applies the decision. Flow's Dev UI
draws the workflow as a diagram. [`ClaimIntakeDispatcher`](../../src/main/java/org/parasol/intake/dispatch/ClaimIntakeDispatcher.java) does the checks before a run (loop and duplicate checks,
claim match, sender check), keeps each sender's emails in order, and starts the run; nothing waits for
it. Ordering by sender covers ordering by claim, because a claim only ever matches its own address.
The app runs as a **single replica**: canceling a run and delivering the decision event both happen
in-process.

**Resolving the claim.** Before the agents, a `resolveClaim` step handles an email that code couldn't
match but whose sender has pending claims. [`ClaimResolver`](../../src/main/java/org/parasol/intake/agent/triage/ClaimResolver.java) (an LLM service, not part of the agent
topology) gets the email and those claims (number, short summary, what we asked for) and answers one of
them, a new claim, or unsure; code accepts only a claim from that list. It only ever offers the sender
their own claims, so the "which claim?" reply leaks nothing even if `From:` is spoofed.

**The agents** are one workflow step. [`ClaimsMailboxAgent`](../../src/main/java/org/parasol/intake/agent/ClaimsMailboxAgent.java) is the root (a sequence), called with the
email, the matched claim (or none) and the claim's history:

- [`EmailClassifierAgent`](../../src/main/java/org/parasol/intake/agent/triage/EmailClassifierAgent.java) (LLM) returns the email type.
- [`EmailRouter`](../../src/main/java/org/parasol/intake/agent/EmailRouter.java) (no LLM) routes on the matched claim first, then on the type:
  - matched pending claims, and unmatched new claims, go to [`ClaimExtractionWorkflow`](../../src/main/java/org/parasol/intake/agent/extraction/ClaimExtractionWorkflow.java): three LLM agents
    in parallel, [`ClaimSummaryAgent`](../../src/main/java/org/parasol/intake/agent/extraction/ClaimSummaryAgent.java), [`ClaimSentimentAgent`](../../src/main/java/org/parasol/intake/agent/extraction/ClaimSentimentAgent.java) and [`IncidentDetailsAgent`](../../src/main/java/org/parasol/intake/agent/extraction/IncidentDetailsAgent.java) (a flag for whether the
    correspondence says what happened, date, optional time, location, category, stated policy number; the text of what
    happened is the summary agent's job). The incident time is never required and never one of the items a customer is
    asked for — only the date, location, category and whether the incident was described (`IncidentDetails.incidentDescribed`)
    can be missing.
  - matched claims in any other status go to [`ClaimFollowUpAgent`](../../src/main/java/org/parasol/intake/agent/triage/ClaimFollowUpAgent.java) (LLM), which writes the status
    answer using a read-only status tool. The root binds the matched claim before the call. The tool takes
    no arguments, so the model cannot select a different claim.
  - unmatched "not a claim" and "follow-up" emails go to [`UnmatchedEmailAgent`](../../src/main/java/org/parasol/intake/agent/triage/UnmatchedEmailAgent.java) (no LLM) for those two outcomes.

Flow runs each composite (sequence, router, parallel) as its own sub-workflow, and the parallel one really
runs in parallel. The root returns the classifier's label and the router's outcome together as a
[`ClassifiedOutcome`](../../src/main/java/org/parasol/intake/model/ClassifiedOutcome.java). The agents have no side effects and never
pause. All LLM agents use the `claim-intake` model. They're stateless (no chat memory, no retrieval over
the policy PDF): the workflow passes the claim's history (correspondence, fields extracted so far, items
requested) in on every run.

**The review decision** (`POST /api/db/claims/{id}/review-decision`) claims the review under the claim's
lock, checks that the claim's run has reached its wait and is hosted in this instance (409 if it hasn't; the run records the wait itself just before it waits), and
moves the review to "being decided" in that transaction. After the commit it publishes the decision event, and keeps republishing it (every 250 ms, up to 20 times) until the
run has taken it, then returns 202; the waiting run applies it. A decision nobody takes puts the review back to open (409). The intake runs as a single replica,
so the run is always in the instance that took the request.
The decision also carries the claim's fields as the reviewer confirmed or corrected them: every field is either given a
value or asked of the customer, and nothing is queued unless the claim is still `Pending Review` at the version the
reviewer saw and the values fit the claim (400/409/422). The run sets them along with the new status. A separate
`POST /api/db/claims/{id}/sentiment` re-runs only the sentiment agent for a claim under review.

**Observability.** The goal is that every span of a claim's runs carries the same
`gen_ai.conversation.id`, so Langfuse groups each claim into one session. One run is still several
traces — Flow's persistence alone emits roughly 58 root traces per run — and the shared id is what
ties them together. The id is OTel baggage inside a step and a span attribute everywhere. The code that carries it across
the chat, Flow and the agents is our own framework-neutral package, `ai.scoring.conversation`, kept
separate so it can later become its own library. It has a small core (the conversation context, a span
processor that stamps the id, and a "conversation ended" event), one adapter per framework, and no intake
code. The intake itself touches neither that package nor OTel baggage: it only creates each run with the claim's
conversation id as Flow instance metadata, under `gen_ai.conversation.id` (`ClaimIntakeFlow.newRun`, the one place a run
is created). The package's Flow adapter does the rest by observing Flow: a listener records which run has which id, a span
processor stamps Flow's own spans, and a task proxy puts the id in baggage around each step, so the AI, database and mail
spans and the generated agent sub-workflows started inside it carry it too. `IntakeSpanPropagationTests` checks
that concurrent runs keep their own IDs. Quarkus 4 restores the previous context after a propagated task.
[`OtelContextLeakGuardTests`](../../src/test/java/ai/scoring/conversation/quarkus/OtelContextLeakGuardTests.java)
covers pooled threads and inline execution for [quarkus#54354](https://github.com/quarkusio/quarkus/issues/54354).

- Flow types the `workflow.execute` spans of generated agentic workflows `invoke_agent` itself (since quarkus-flow 1.4.0,
  [quarkus-flow#1122](https://github.com/quarkiverse/quarkus-flow/issues/1122)), and the app types its `task.execute` spans
  `chain` for Langfuse.
- `ClaimsMailboxAgent` extends `MonitoredAgent` for the agentic Dev UI. Its execution finishes before the
  workflow waits for review. Since agent inputs include correspondence, [`AgentMonitorConfigurer`](../../src/main/java/org/parasol/intake/agent/AgentMonitorConfigurer.java)
  disables retention of completed executions outside dev mode.
- IMAP and SMTP calls get `CLIENT` spans without addresses, and `claim.intake.*` meters count emails, replies, review
  decisions and failures, time what the claimant waits for, and show the backlog, the routing mix, how complete the agents' extractions are and how
  often a reviewer overrides them.

The chat moves onto the same package, and session scoring becomes a listener for a "conversation ended"
event. Nothing in the intake ends a conversation yet, so intake LLM calls get tier-1 scores but claims get
no session score.

The [application POM](../../pom.xml) imports the Flow 2.0.0-CR1 BOM on Quarkus 4.0.2.
Flow's LangChain4j and OpenTelemetry integrations are Preview extensions. See the
[reproducer results for trace propagation, parallel execution and cancellation](../../.tasks/gh326-quarkus4-follow-ups/PLAN.md#task-03--flow-reproducers)
and the [original design experiments](../../.tasks/05-gh216-agentic-email-intake/spike-results-flow.md).
