# Task 01 — Restore one Playwright boot per profile

**Type** Test infrastructure and upstream reproduction

## Goal

Run all five UI classes on one Quarkus application per Maven profile with the default Playwright browser arguments.

## What to Do

1. Keep the 4.0.1 upgrade from #324. Add a test-only `@UiPlaywright` annotation with runtime retention and
   `@WithTestResource(scope = MATCHING_RESOURCES)`. Its nested resource accepts the custom annotation, reads
   the actual `@WithPlaywright` from its type, and forwards it to `QuarkusPlaywrightManager`. Delegate Dev Services
   context, startup, injection and shutdown to that same instance.
2. Replace the direct annotation on `PlaywrightTests` with `@UiPlaywright`. Delete the obsolete comment and the
   empty `args` override. Keep `recordVideoDir = "target/playwright"` and `slowMo = 500` on the wrapper.

3. Run the UI classes together in each profile. Save each run's full output separately and check its exit status.

   ```bash
   ./mvnw -B clean test -Pollama -Dquarkus.langchain4j.ollama.devservices.enabled=false -Dtest='org.parasol.ui.*Tests'
   OPENAI_API_KEY=change-me COHERE_API_KEY=change-me GEMINI_API_KEY=change-me \
     ./mvnw -B clean test -Pollama-openai -Dtest='org.parasol.ui.*Tests'
   ```

   Both commands use an existing Ollama server. Only the first profile provides the Ollama extension. The second
   uses the CI placeholder keys because the OpenAI client requires a key even when calling local Ollama.

4. For each run, inspect the `Running` lines and test summaries for `ClaimImagesPageTests`,
   `ClaimReviewPanelPageTests`, `ClaimsDetailPageTests`, `ClaimsListPageTests` and `RoundcubeClaimIntakeE2ETests`.
   Look for one `parasol-app ... (powered by Quarkus ... ) started` line and no shutdown until all five finish.
   Check the videos in `target/playwright` before the next clean build.
5. Review the local upstream draft. Validate its reduced example separately before
   claiming results for it. Record the actual application results in [PLAN.md](PLAN.md#outcomes).

## Files/Areas

- Add `UiPlaywright.java` beside [PlaywrightTests.java](../../src/test/java/org/parasol/ui/PlaywrightTests.java).
- [UiTestProfile.java](../../src/test/java/org/parasol/ui/UiTestProfile.java) for shared model, Jest and Roundcube behavior
- [CLAUDE.md](../../CLAUDE.md) under Testing and the [earlier investigation](../06-test-profile-consolidation/PLAN.md)

## Key Points

[Quarkus #57465](https://github.com/quarkusio/quarkus/pull/57465) made annotation array values compare and render
by content. Quarkus 4.0.2 includes that change, so the default `--disable-gpu` argument can be restored.

[Quarkus Playwright #265](https://github.com/quarkiverse/quarkus-playwright/pull/265) introduced a separate cause.
With `restrictToAnnotatedClass = true`, Quarkus gives each class a unique reload group even when annotation values
match. Moving the same restricted annotation to another superclass would preserve that behavior.

Quarkus 4.0.2 checks one level of meta-annotations for test resources. A wrapper with only `@WithPlaywright`
registers nothing. Registering the Playwright manager directly on the wrapper passes it the wrong annotation type.
Recheck resource discovery when upgrading Quarkus, especially after [#58225](https://github.com/quarkusio/quarkus/pull/58225).
Remove the workaround when the extension can share identical settings, isolate differing settings and leave
non-UI tests free of Playwright.

## Done When

- [x] The 4.0.1 workaround and the condition for removing it are documented.
- [x] The default arguments are restored and the obsolete comment is gone.
- [x] All five classes pass in both focused runs with one boot each, including the Roundcube scenario.
- [x] Videos are produced and the shared profile still runs Jest.
- [x] The evidence and upstream draft distinguish the array bug from the 4.0.1 scope change.
