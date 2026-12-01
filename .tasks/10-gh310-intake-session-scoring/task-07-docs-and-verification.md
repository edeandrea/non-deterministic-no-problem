# Task 07: Documentation, Diagrams, Full Verification and the PR

**Type:** Documentation + verification

## Goal

Every document matches the code, the full build is green under both CI profiles, the demo works end to end in dev mode,
and the PR is open (after the user confirms).

## What to Do

1. **Documents:** sweep every one, not only these.
   - **CLAUDE.md:**
     - *AI quality layer* (tier 2 and the dataset naming invariant);
     - *Conversation core* (the end signal, the agentic adapter);
     - *What else the intake's observability adds*;
     - *Testing*;
     - drop "The intake never ends a chat scope, so its runs aren't scored", wherever it appears.
   - **`langfuse-evaluation.md`:** tier 2 for intake sessions, and the dataset kinds and naming.
   - **`docs/design/email-claim-intake.md`:** replace "Nothing in the intake ends a conversation yet …".
   - **`docs/email-claim-intake-demo.md`:** what to show in Langfuse (the turns, the session score, the per-agent and
     conversation datasets).
   - **README:** the Langfuse integration notes.
   - **Diagrams:** `docs/continuous-scoring-architecture.puml`, `docs/continuous-scoring-sequence.puml`,
     `docs/claim-intake-flow.puml`, and any `docs/design/claim-intake-*.puml` that shows observability. Re-render with
     `./docs/render-diagrams.sh`.
2. **Full verification:** `./mvnw -B clean verify -Pollama` and `./mvnw -B clean verify -Pollama-openai`.
3. **End to end in dev mode** (`./mvnw quarkus:dev`):
   - let `DevClaimEmailSeeder` send its two sample claims;
   - answer the missing field from Roundcube;
   - mark both claims ready in the review panel;
   - in Langfuse, check each claim's session shows its turns and one session score, the per-agent datasets hold items
     with argument inputs (and prompts for LLM-backed agents), and the conversation dataset holds one item per claim.
4. **The `%drift` path:** if task 02 changed or migrated the chat's dataset names, check drift detection still finds its
   samples (the gated `DriftDetectionTests`, if keys are available), or record why it couldn't be run.
5. **PR (confirm first):** branch `gh310-intake-session-scoring`, title *Session-score the email intake's
   conversations*, body ending `Closes #310`. No closing keyword in the title. If CI should run on PRs into a long-lived
   branch, add it to the workflow's `pull_request` trigger (see CLAUDE.md → CI).

## Key Points

- **A green build isn't a green demo.** The dev-mode run uses real models, so it's the check that the judge's prompt and
  the turn data make sense together.
- **Don't edit a test assertion to make it pass;** raise it.

## Done When

- [ ] Every affected document and diagram is updated, and the diagrams are re-rendered.
- [ ] `./mvnw -B clean verify` is green under `-Pollama` and `-Pollama-openai`.
- [ ] The dev-mode end-to-end check is done, with what Langfuse showed recorded in `PLAN.md` → Task Outcomes.
- [ ] The PR is opened, after confirmation.
