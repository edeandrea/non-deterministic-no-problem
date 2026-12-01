# Task 05: The Intake's Turns and Conversation End, as Span Attributes

**Type:** Feature

## Goal

The intake describes its conversation on its own spans, through the string-keyed contract, with no reference to
`ai.scoring` or Langfuse:
- **One turn per reply it sends.** The input is the customer's email, or the reviewer's decision. The output is the reply
  as sent. The turn also carries its outcome: the classification, the matched-claim kind and the items asked for.
- **Exactly one end, when a claim goes `In Process`.** It carries the approved claim, the agents' values from before the
  review, the overridden flag and the conversation dataset's name.

## What to Do

1. **Design first.** Present every changed file in full, and wait for approval.
2. **The sent text:** `IntakeReplySender`'s send methods return what was sent. `ReplyRecorder` already gets
   `Mail.getText()` after the send. The methods stay blocking, keep their overloads, and take no `Optional` parameters
   (CLAUDE.md).
3. **`ConversationTurn` activity** (name to confirm), published by each reply step after its send:
   - which steps: `ReplySteps`' four and `ReviewDecisionSteps`' two;
   - role (`customer` or `reviewer` for the input side);
   - input: the customer's stripped email capped at `parasol.intake.limits.max-body-characters`, or the decision as
     outcome and asked items only;
   - output: the reply text;
   - outcome: email type, `MatchedClaimKind`, asked items.

   Decide whether it's an `IntakeActivity` (it carries text, so `IntakeMetrics` must never observe it, which the
   interface's Javadoc then has to say) or its own CDI event in `observability`.
4. **The end:** `applyReady` publishes the end inside its transaction, observed `AFTER_SUCCESS`, so a rolled-back decision
   ends nothing. It's either a new `ConversationCompleted` or `ClaimCompleted` extended. It carries:
   - the approved fields: summary, category, incident date and time, location, policy number;
   - the agents' values, read **before** `applyTo`, where the agreement is already computed;
   - the `ReviewAgreement`.
5. **`IntakeSpanAttributes` writes both** onto `Span.current()`, which task 01 confirmed is the step's `task.execute`
   span:
   - turn attributes: `conversation.turn.role`, `.input`, `.output`, `.outcome` (JSON);
   - end attributes: `conversation.ended`, `.outcome`, `.metadata`, `.dataset.name` = `claim-intake`, or whatever task 02
     names it.

   The keys are the intake's own constants, written to match task 03's documented contract.
6. **Photos:** a turn references its images by id (`ClaimImage` ids from the correspondence). It never carries bytes.

## Files/Areas

- `src/main/java/org/parasol/intake/reply/IntakeReplySender.java`, `ReplyRecorder.java`
- `src/main/java/org/parasol/intake/workflow/mail/ReplySteps.java`
- `src/main/java/org/parasol/intake/workflow/review/ReviewDecisionSteps.java`
- `src/main/java/org/parasol/intake/observability/IntakeActivity.java`, `IntakeSpanAttributes.java`
- Tests: a workflow test in the bare `%test` group through `IntakeScenario` / `IntakeFlowTestBase`. Cover a complete
  claim to `READY`, then a claim missing a field, the customer's answer and `READY`. `IntakeReplySenderTests` cover the
  returned text.
- Docs: CLAUDE.md → *What else the intake's observability adds*, and the `IntakeActivity` list.

## Key Points

- **The intake still references nothing in `ai.scoring`.** `DomainBoundaryArchTests`, `IntakeArchTests` and
  `ConversationLayeringArchTests` pass unchanged.
- **Bounded meter tags:** no text from these events may reach a meter (`IntakeMetrics`). `IntakeMetricsTests` pins the tag
  schema.
- **Where the email is decides what its sender hears** (CLAUDE.md, Gotchas): a run that faults after filing sends no
  reply, so it records no turn.
- **The send failing after the decision commits** (`sendAfterCommit` logs and carries on) still ends the conversation;
  that turn has no output. Say so, and test it if it's cheap.
- **A recovered email** (`ProcessingRecovery`, `IntakeRun.resumesReply`) must not record a second turn for a reply
  already sent.
- **No new `@TestProfile`.**

## Done When

- [ ] Every reply the intake sends produces exactly one turn span with role, input, output and outcome.
- [ ] A claim marked ready produces exactly one end span, after the commit, with the approved fields, the agents'
  pre-review values and the agreement. A rolled-back or faulted decision produces none.
- [ ] `*ArchTests`, `IntakeMetricsTests`, `IntakeTracingTests` and `IntakeSpanPropagationTests` pass.
- [ ] CLAUDE.md is updated.
