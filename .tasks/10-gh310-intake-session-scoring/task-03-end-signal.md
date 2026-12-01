# Task 03: The Conversation Core's End Signal (`ConversationEndSpanProcessor`)

**Type:** Feature

## Goal

Something outside `ai.scoring` can end a conversation without referencing it. It does so by ending a span that carries
`conversation.ended=true` (plus `gen_ai.conversation.id`). When such a span ends, the conversation core fires
`ConversationEndedEvent` through `ConversationEvents.ended`, exactly once.

## What to Do

1. **Design first.** Present the class and every affected file in full, and wait for approval.
2. **`ai.scoring.conversation.ConversationEndSpanProcessor`:**
   - An OTel `SpanProcessor` in the core, next to `ConversationIdSpanProcessor`; OTel SDK and CDI only.
   - In `onEnd`, it fires for a span carrying `conversation.ended=true` and a non-blank `gen_ai.conversation.id`.
   - The attribute key is a public constant documented as the contract, the way
     `FlowConversationListener.CONVERSATION_ID_METADATA` is. The app uses it by string, since it can't import the constant.
   - Firing is asynchronous already (`fireAsync`), so `onEnd` never blocks the exporter thread.
   - Decide, and record in `PLAN.md`, whether the attribute name stays `conversation.ended` or is namespaced. Don't squat
     the `gen_ai.*` semantic-convention namespace with a non-standard key.
3. **Duplicates:** a conversation should be scored once. Decide whether the processor guards against a second end span
   for the same id (a requeued or retried decision step), or whether the intake guarantees one. Record why.
4. **The chat stays as it is** (`ConversationalBaggageHandler` fires on `ChatScopeEnded`). Say in the processor's Javadoc
   that it's the framework-neutral way in.

## Files/Areas

- `src/main/java/ai/scoring/conversation/ConversationEndSpanProcessor.java` (new)
- `src/test/java/ai/scoring/conversation/ConversationEndSpanProcessorTests.java` (new)
- Docs: CLAUDE.md → *Conversation core* (Core list).

## Key Points

- **Plain unit tests, following the existing `ConversationIdSpanProcessor` tests:** an SDK `SdkTracerProvider` with the
  processor and a mocked or recording `ConversationEvents`. No application boot.
- **`ConversationLayeringArchTests` must still pass:** the core references no adapter, no framework and nothing in
  `org.parasol`.
- JBoss `Logger` if it logs (the core may not reference `io.quarkus`), like `ConversationEvents`.

## Done When

- [ ] The processor exists and the event fires once for an end span, and never for a span without the flag or without
  a conversation id.
- [ ] The duplicate decision is recorded and tested.
- [ ] `./mvnw test -Dtest='*ArchTests,ConversationEndSpanProcessorTests'` is green.
- [ ] CLAUDE.md's *Conversation core* section is updated.
