# flake-hunter

**English** | [简体中文](README.zh-CN.md)

[![CI](https://github.com/sytbiu/flake-hunter/actions/workflows/ci.yml/badge.svg)](https://github.com/sytbiu/flake-hunter/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
![Java 17+](https://img.shields.io/badge/java-17%2B-orange)

Find out **why** a JUnit test is flaky, not just that it is.

Point it at a test that passes on your machine and fails on CI (or fails "sometimes"), and
flake-hunter runs it in fresh JVMs under controlled conditions until it can tell you:

- **which other test breaks it** — shrunk to the smallest set that still breaks it, and checked again;
- **what that test leaked** — the static field, system property, default time zone or locale,
  thread or file that is different when your test starts;
- **which test undoes it** — a hint for where the cleanup belongs;
- **which time zones and locales break it** — the classic "works in New York, fails in Berlin";
- or that the test **is flaky on its own** (timing, threads, randomness), so test order is not the cause.

Works with Maven and Gradle projects without touching your build files (it reads Surefire's
settings, so tests run the way `mvn test` runs them), as a command-line tool or as an
[MCP server](#use-it-from-an-ai-agent-mcp) for AI coding agents.

## Example

The [demo shop](examples/demo-shop) has a test that fails in `mvn test` but passes when run alone:

```
$ flake-hunter diagnose CheckoutTest#rejectsHugeOrders --project examples/demo-shop
```

```markdown
# flake-hunter: demo.shop.CheckoutTest#rejectsHugeOrders   (shortened)

**Order-dependent.** CheckoutTest#rejectsHugeOrders passes alone but fails when
BulkOrderTest#wholesaleCustomersBuyMore runs before it (every time).

## What is different when the test starts

| What                                          | alone | after BulkOrderTest#wholesaleCustomersBuyMore |
|-----------------------------------------------|-------|-----------------------------------------------|
| static field `demo.shop.Settings.maxItemsPerOrder` | `10`  | `100`                                     |

## A test that undoes it

SettingsResetTest#defaultsCanBeRestored makes the test pass again when it runs between the
polluter and the test.

## How to fix it

- Static state: reset the static fields listed above in an @AfterEach of
  BulkOrderTest#wholesaleCustomersBuyMore, or better, stop sharing them.

## Reproduce

flake-hunter run --project examples/demo-shop 'demo.shop.BulkOrderTest#wholesaleCustomersBuyMore' 'demo.shop.CheckoutTest#rejectsHugeOrders'    # fails
flake-hunter run --project examples/demo-shop 'demo.shop.CheckoutTest#rejectsHugeOrders'    # passes
```

Other tests in the demo show the other kinds of flakiness:

| Test | What flake-hunter reports |
|---|---|
| `DiscountTest#vipGetsAQuarterOff` | Fails alone; passes only after `DiscountTest#loadsCodes`, which fills `Discounts.CODES` (`HashMap(size=0)` → `HashMap(size=2)["VIP"=25, "WELCOME10"=10]`). |
| `FormattingTest#formatsCents` | Fails under `de-DE` and `tr-TR` (`12,50`) and `ar-SA` (`١٢٫٥٠`). |
| `FormattingTest#slugsAreLowercase` | Fails only under `tr-TR`: the Turkish dotless i. |
| `FormattingTest#invoiceIsDueInThirtyDays` | Fails in time zones where today's date is not UTC's date. |

## On a real project

On [Apache Commons Lang](https://github.com/apache/commons-lang) (6,333 test methods, commit
`9f8fbc0` of Dec 22, 2026), `flake-hunter scan` found that one shuffled order made 3,420 tests fail
with the same message. `flake-hunter diagnose StringUtilsTrimTest#testTrim` then narrowed the
6,295 tests that ran before it down to one,
`AnnotationEqualsTest#toStringRejectsPackagePrivateAnnotationsWithoutForcedAccess`, and showed
what it leaves behind:

| What | alone | after the polluter |
|---|---|---|
| static field `ToStringStyle.REGISTRY` | `ThreadLocal(this thread: IdentityHashMap(size=0))` | `ThreadLocal(this thread: IdentityHashMap(size=1)[...$Proxy14{}=null])` |

That test makes `AnnotationUtils.toString` throw halfway through building the string, and the
annotation stays registered in `ToStringStyle`'s thread-local registry. Every later test that
checks the registry in `@AfterEach` then fails. It took 13 minutes and 49 test JVMs.

## Install

Requires Java 17 or newer to run (your project's tests can target older Java versions).

```sh
git clone https://github.com/sytbiu/flake-hunter.git
cd flake-hunter
mvn -B package -DskipTests
alias flake-hunter="java -jar $PWD/target/flake-hunter-0.1.0-SNAPSHOT.jar"
```

## Usage

```sh
flake-hunter diagnose <test> [options]   # why does this test pass and fail?
flake-hunter scan [options]              # which tests depend on the order they run in?
flake-hunter run <test>... [options]     # run tests in exactly this order, in a fresh JVM
flake-hunter list [options]              # list the test methods it finds
flake-hunter mcp                         # MCP server on stdio
```

A test can be written `com.example.FooTest#bar`, `FooTest#bar`, `FooTest.bar`,
`FooTest#bar(int)` or `Outer.Inner#bar`.

Useful options (`flake-hunter --help` lists all):

| Option | Meaning |
|---|---|
| `--project <dir>` | Build root with `pom.xml` or `build.gradle` (default: current directory). |
| `--module <path>` | Module inside a multi-module build, e.g. `services/api`. |
| `--build none --classpath <cp> --test-classes <dir>` | Skip the build tool and use this classpath. |
| `--jvm-arg <arg>` | JVM argument for every test run, e.g. the `argLine` from your Surefire config. |
| `--runs <n>` / `--orders <n>` | Runs of the test alone (5) and shuffled suite orders to try (4). |
| `--no-env` | Skip the time zone and locale probes. |
| `--budget <minutes>` / `--max-runs <n>` | Stop and report what was found so far. |
| `--json <file>` | Also write the result as JSON. |

`scan` exits with code 1 when it finds order-dependent tests, so it can run as a nightly CI job.

## How it works

1. **The test alone, several times.** Each run is a new JVM. If it fails only some of the time,
   the order of tests can't be the cause: flake-hunter says so and looks at the failure for
   hints (timeouts, ports in use, concurrent modification, collection order).
2. **Time zones and locales.** The test runs alone under UTC, America/New_York, Asia/Kolkata,
   UTC+14, UTC−12, a zone where it is just before midnight right now, and the tr-TR, de-DE and
   ar-SA locales. A different result has to show up twice before it is reported.
3. **Suite orders.** The default order, then all other classes first with the test last, then
   shuffled orders, until the test fails (or, for a test that fails alone, passes). The order
   has to give the same result twice.
4. **Smallest culprit.** [Delta debugging](https://www.st.cs.uni-saarland.de/dd/) (ddmin)
   shrinks the tests that ran before it to a minimal set that still breaks it, keeping their
   order. The result is run again to confirm it.
5. **What leaked.** Just before the test starts, a small Java agent writes down the static fields
   of your project's classes, system properties, the default time zone and locale, live
   threads and files in the working directory — once with the test alone and once after the
   culprit, each twice in separate JVMs. Only differences that are the same both times are
   reported, so counters and timestamps don't show up as noise. It reads only classes that are
   already initialized (it asks the JVM), so it never runs a static initializer early.
6. **A cleaner.** Tests that make the test pass again when they run between the culprit and the
   test.

JUnit runs a test class as one block, so orders are sequences of class blocks; flake-hunter
installs its own class and method orderers to run exactly the order it wants, and checks the
order that really ran.

## Use it from an AI agent (MCP)

Agents usually "fix" a flaky test by re-running it or adding a retry. With this server they can
ask what is actually wrong. Add it to Claude Code, Claude Desktop, Cursor or any MCP client:

```json
{
  "mcpServers": {
    "flake-hunter": {
      "command": "java",
      "args": ["-jar", "/path/to/flake-hunter-0.1.0-SNAPSHOT.jar", "mcp"]
    }
  }
}
```

| Tool | What it does |
|---|---|
| `diagnose_flaky_test` | Everything above for one test; Markdown plus structured JSON. |
| `scan_test_order` | Runs the suite in several orders and lists order-dependent tests. |
| `run_tests_in_order` | Runs tests in an exact order, e.g. to check that a fix works. |
| `list_tests` | Lists the test methods. |

These tools build the project and run its tests, so they can take minutes, and they are marked
as not read-only. The agent skill in [`skill/flaky-java-test`](skill/flaky-java-test/SKILL.md)
tells an assistant when to use them and how to fix what they find.

## Compared with other tools

| | flake-hunter | [iDFlakies](https://github.com/UT-SE-Research/iDFlakies) | [NonDex](https://github.com/TestingResearchIllinois/NonDex) | Surefire `rerunFailingTestsCount` / Gradle test-retry |
|---|---|---|---|---|
| Finds the test that pollutes yours | yes, minimal set | yes | no | no |
| Says what state leaked | yes | no | no | no |
| Time zone and locale sensitivity | yes | no | no | no |
| HashMap/HashSet order assumptions | no (use NonDex) | no | yes | no |
| Changes to your build | none | plugin in pom / build.gradle | plugin | config |

The polluter / victim / cleaner ideas come from the research behind iDFlakies and iFixFlakies,
which remain the better choice for JUnit 4 suites and for studies across many projects. NonDex is complementary: it finds tests that rely on the
iteration order of hash-based collections.

## Limitations

- Order control is for JUnit Jupiter (JUnit 5.8 or newer, and JUnit 6). JUnit 4 tests run
  through the Vintage engine are run and reported, but their order inside a class is JUnit 4's.
- A class with its own `@TestMethodOrder` keeps that order; flake-hunter reports the order that
  actually ran.
- Static fields are compared for your project's own classes, not for libraries (for example a
  logging framework's or Spring's caches). If the culprit is found but no difference shows up,
  the report says where else to look.
- Time-of-day bugs are only probed through time zones; the clock itself is not faked.
- Test runs are sequential; parallel execution configured in `junit-platform.properties` is
  turned off during diagnosis.
- From Maven, Surefire's `argLine`, `systemPropertyVariables`, `environmentVariables`,
  `includes`/`excludes` and `groups` are read from the effective POM (late-bound `@{...}`
  references such as JaCoCo's agent are left out). From Gradle, the `test` task's
  `systemProperties`, `jvmArgs` and JUnit tags. Anything else your CI passes to the test JVM,
  add with `--jvm-arg`.

## License

MIT. Written with the help of an AI coding assistant; the behaviour described here is covered
by the test suite, which runs real JUnit tests in real JVMs.
