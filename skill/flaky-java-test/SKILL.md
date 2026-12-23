---
name: flaky-java-test
description: Find and fix the cause of a flaky JUnit test in a Java project (Maven or Gradle) with the flake-hunter MCP server. Use when a Java test passes sometimes and fails sometimes, passes alone but fails in the full suite, or passes locally but fails on CI. 用于排查 Java 项目里时好时坏的 JUnit 测试。
---

# Fixing a flaky JUnit test

Don't re-run the test until it passes, and don't add a retry. Find the cause first.

## 1. Diagnose

Call `diagnose_flaky_test` with the build root (absolute path) and the test, e.g.
`com.shop.CheckoutTest#addsUpTheCart`. For a multi-module build also pass `module`. If the
project's CI passes JVM options to tests (Surefire `argLine` is read automatically for Maven,
the `test` task for Gradle), pass anything else in `jvm_args`.

If you don't know which test is flaky, call `scan_test_order` first and diagnose each test it lists.

## 2. Read the findings

- **Order-dependent**: another test (the polluter) leaves state behind. The report shows the
  exact state that differs, e.g. `static field Settings.currency: "USD" → "EUR"`. Fix the
  polluter: restore the state in its `@AfterEach`, or stop sharing the state (inject it, create
  it per test). If a cleaner test is listed, it shows what resetting looks like.
- **Depends on another test**: the test only passes when another test sets something up first.
  Make the test set up its own state in `@BeforeEach`.
- **Depends on time zone or locale**: pass a `Locale` or `Locale.ROOT` to formatting and case
  conversion; pass a `Clock`/`ZoneId` instead of calling `now()` with the default zone. In
  tests, JUnit Pioneer's `@DefaultLocale` / `@DefaultTimeZone` pin and restore them.
- **Flaky on its own**: order is not the cause. Look at timing (sleeps, timeouts, async work),
  threads, unseeded randomness, ports, network. The hints in the report point at the likely one.
- **Not reproduced**: say so. Don't invent a cause. Ask how CI runs the tests (JVM options,
  parallelism, environment) and pass those settings.

Quote the evidence (the changed field, the failing order) when you explain the cause.

## 3. Check the fix

Run the failing order from the report's "Reproduce" section with `run_tests_in_order`. It must
pass now, and the test must still pass alone. Then run the project's normal test command.

Fix the polluter rather than the victim when the polluter leaks state: other tests can be its
victims too.
