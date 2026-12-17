# Task 03 — Run the Flow reproducers against the application versions

**Type** External verification

## Goal

Record how Flow 2.0.0-CR1 behaves on Quarkus 4.0.2 for all three upstream scenarios. Keep the reproducer work
isolated from this application's build.

## What to Do

1. Use a disposable checkout of [edeandrea/quarkus-flow-reproducers](https://github.com/edeandrea/quarkus-flow-reproducers).
   The baseline inspected during planning was [`1d4d3a5`](https://github.com/edeandrea/quarkus-flow-reproducers/tree/1d4d3a5c6ba9c7afbd86d6115ca6ea916cde6413).
   Record the checkout's actual SHA and run its own Maven wrapper on Java 25.
2. Edit the disposable POM directly. Match the application's BOM versions and import order, including the
   LangChain4j override. Use the Flow BOM to align transitive dependencies. Preserve the original test assertions.

   | Component | Version |
   | --- | --- |
   | Quarkus platform and Maven plugin | 4.0.2 |
   | LangChain4j BOM | 1.25.0 |
   | Quarkus LangChain4j BOM | 2.0.0 |
   | Quarkus Flow BOM and extensions | 2.0.0-CR1 |

3. Adapt the harness only as required for Quarkus 4, starting with `quarkus-junit5` to `quarkus-junit`.
   Record any plugin, dependency or source changes needed to compile. Keep the fake OpenAI endpoint and
   in-memory span exporter. No external model is needed.
4. Run `./mvnw -B clean test`. Inspect the test bootstrap model from that run, including the full `-CR1` suffix.

   ```bash
   strings -n 8 target/quarkus/bootstrap/test-app-model.dat |
     grep -oE '[a-z0-9.]+:[a-z0-9-]+::jar:[0-9A-Za-z.-]+' |
     grep -E ':(quarkus-core|quarkus-flow|quarkus-langchain4j-agentic|langchain4j|langchain4j-agentic)::' |
     sort -u
   ```

5. Compare the loaded versions with the application. If they differ, correct the disposable POM and rerun.
   Capture the test totals, span output and any failure per scenario in [PLAN.md](PLAN.md#outcomes).

| Issue and test class | Evidence to capture |
| --- | --- |
| [#1056](https://github.com/quarkiverse/quarkus-flow/issues/1056) `Issue1056TraceContextTests` | The task span is current. Sub-workflows and AI calls share the trace. |
| [#1057](https://github.com/quarkiverse/quarkus-flow/issues/1057) `Issue1057ParallelExecutorTests` | The parallel agent executes with its custom executor. |
| [#1058](https://github.com/quarkiverse/quarkus-flow/issues/1058) `Issue1058CancelSpanTests` | All ten canceled waiting instances export their workflow spans. |

## Files/Areas

- The external checkout's POM, test reports and bootstrap model
- [Application dependency management](../../pom.xml) and [the earlier bootstrap finding](../05-gh216-agentic-email-intake/PLAN.md)

## Key Points

The earlier intake investigation found that a command-line `-Dquarkus.flow.version` could leave the test
bootstrap using the original version. Check what was loaded. Separate harness failures from failed behavior
assertions. A build that never runs a scenario leaves that scenario unverified.

## Done When

- [x] The reproducer revision, compatibility edits and all four loaded versions are recorded.
- [x] All three classes ran and every scenario has a result, including relevant trace or exception details.
- [x] Any regression is called out for #326. No application BOM or upstream repository was changed by this task.

See the [verification results and cancellation warning](PLAN.md#task-03--flow-reproducers).
