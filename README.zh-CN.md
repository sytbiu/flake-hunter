# flake-hunter

[English](README.md) | **简体中文**

[![CI](https://github.com/sytbiu/flake-hunter/actions/workflows/ci.yml/badge.svg)](https://github.com/sytbiu/flake-hunter/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
![Java 17+](https://img.shields.io/badge/java-17%2B-orange)

不只告诉你某个 JUnit 测试“不稳定”，而是查出它**为什么**不稳定。

把一个“本地能过、CI 上挂”或者“时好时坏”的测试交给 flake-hunter，它会在全新的 JVM 里、在受控条件下反复运行，直到能告诉你：

- **是哪个测试把它搞坏的**：缩到仍能复现的最小测试集合（污染者），并再跑一遍确认；
- **那个测试泄漏了什么**：你的测试开始时，哪个静态字段、系统属性、默认时区或语言、线程、文件和平时不一样；
- **哪个测试能把它恢复**：提示清理代码应该写在哪里；
- **哪些时区和语言环境会让它失败**：经典的“纽约能过、柏林挂掉”；
- 或者这个测试**自己就不稳定**（时序、线程、随机数），跟运行顺序无关。

支持 Maven 和 Gradle 项目，不用改你的构建文件（它会读取 Surefire 的配置，让测试按 `mvn test` 的方式运行）。可以当命令行工具用，也可以作为 [MCP 服务器](#给-ai-编程助手用mcp)给 AI 编程助手调用。

## 示例

[示例商店项目](examples/demo-shop)里有个测试，`mvn test` 时会挂，单独跑却能过：

```
$ flake-hunter diagnose CheckoutTest#rejectsHugeOrders --project examples/demo-shop
```

```markdown
# flake-hunter: demo.shop.CheckoutTest#rejectsHugeOrders   （节选）

**Order-dependent.** CheckoutTest#rejectsHugeOrders passes alone but fails when
BulkOrderTest#wholesaleCustomersBuyMore runs before it (every time).

## What is different when the test starts

| What                                          | alone | after BulkOrderTest#wholesaleCustomersBuyMore |
|-----------------------------------------------|-------|-----------------------------------------------|
| static field `demo.shop.Settings.maxItemsPerOrder` | `10`  | `100`                                     |

## A test that undoes it

SettingsResetTest#defaultsCanBeRestored makes the test pass again when it runs between the
polluter and the test.

## Reproduce

flake-hunter run --project examples/demo-shop 'demo.shop.BulkOrderTest#wholesaleCustomersBuyMore' 'demo.shop.CheckoutTest#rejectsHugeOrders'    # fails
flake-hunter run --project examples/demo-shop 'demo.shop.CheckoutTest#rejectsHugeOrders'    # passes
```

意思是：`BulkOrderTest` 把全局的“每单最多件数”从 10 改成 100 后没有改回去，于是后面检查“超量订单要报错”的测试就挂了；`SettingsResetTest` 会把它改回来，所以修复方法是在 `BulkOrderTest` 的 `@AfterEach` 里恢复这个值，或者干脆不要共享这个静态状态。

示例项目里的其他测试展示了另外几种不稳定：

| 测试 | flake-hunter 的结论 |
|---|---|
| `DiscountTest#vipGetsAQuarterOff` | 单独跑会挂；只有 `DiscountTest#loadsCodes` 先跑、往 `Discounts.CODES` 里填了数据才能过（`HashMap(size=0)` → `HashMap(size=2)["VIP"=25, "WELCOME10"=10]`）。 |
| `FormattingTest#formatsCents` | 在 `de-DE`、`tr-TR`（`12,50`）和 `ar-SA`（`١٢٫٥٠`）下会挂。 |
| `FormattingTest#slugsAreLowercase` | 只在 `tr-TR` 下挂：土耳其语的无点 i。 |
| `FormattingTest#invoiceIsDueInThirtyDays` | 在“今天的日期”和 UTC 不同的时区会挂。 |

## 在真实项目上

在 [Apache Commons Lang](https://github.com/apache/commons-lang)（6333 个测试方法，2026 年 12 月 22 日的提交 `9f8fbc0`）上，`flake-hunter scan` 发现某个随机顺序会让 3420 个测试以同样的信息失败。接着 `flake-hunter diagnose StringUtilsTrimTest#testTrim` 把它之前跑过的 6295 个测试缩小到唯一一个：`AnnotationEqualsTest#toStringRejectsPackagePrivateAnnotationsWithoutForcedAccess`，并指出它留下了什么：

| 内容 | 单独运行 | 在污染者之后 |
|---|---|---|
| 静态字段 `ToStringStyle.REGISTRY` | `ThreadLocal(this thread: IdentityHashMap(size=0))` | `ThreadLocal(this thread: IdentityHashMap(size=1)[...$Proxy14{}=null])` |

这个测试会让 `AnnotationUtils.toString` 在拼字符串的半路抛异常，注解对象就一直留在 `ToStringStyle` 的线程本地注册表里。之后每个在 `@AfterEach` 里检查注册表的测试都会失败。整个诊断用了 13 分钟、49 个测试 JVM。

## 安装

运行需要 Java 17 或更高版本（被测项目本身可以面向更老的 Java 版本）。

```sh
git clone https://github.com/sytbiu/flake-hunter.git
cd flake-hunter
mvn -B package -DskipTests
alias flake-hunter="java -jar $PWD/target/flake-hunter-0.1.0-SNAPSHOT.jar"
```

## 用法

```sh
flake-hunter diagnose <测试> [选项]   # 这个测试为什么时好时坏？
flake-hunter scan [选项]              # 哪些测试的结果取决于运行顺序？
flake-hunter run <测试>... [选项]     # 在一个全新 JVM 里按这个顺序运行这些测试
flake-hunter list [选项]              # 列出找到的测试方法
flake-hunter mcp                      # 以 stdio 方式启动 MCP 服务器
```

测试可以写成 `com.example.FooTest#bar`、`FooTest#bar`、`FooTest.bar`、`FooTest#bar(int)` 或 `Outer.Inner#bar`。

常用选项（完整列表见 `flake-hunter --help`）：

| 选项 | 含义 |
|---|---|
| `--project <目录>` | 含 `pom.xml` 或 `build.gradle` 的构建根目录（默认当前目录）。 |
| `--module <路径>` | 多模块项目里的模块，例如 `services/api`。 |
| `--build none --classpath <cp> --test-classes <目录>` | 不用构建工具，直接用给定的 classpath。 |
| `--jvm-arg <参数>` | 每次测试 JVM 都带上的参数，比如 CI 上额外加的 JVM 选项。 |
| `--runs <n>` / `--orders <n>` | 单独运行的次数（默认 5）和尝试的随机顺序数（默认 4）。 |
| `--no-env` | 跳过时区和语言环境探测。 |
| `--budget <分钟>` / `--max-runs <n>` | 到时间或次数就停下，报告目前查到的结果。 |
| `--json <文件>` | 同时输出 JSON 结果。 |

`scan` 发现顺序相关的测试时退出码为 1，可以放进 CI 的夜间任务。

## 工作原理

1. **单独运行几次。** 每次都是新的 JVM。如果单独跑也是有时过有时挂，那就不是顺序问题：flake-hunter 会直接说明，并根据失败信息给出线索（超时、端口占用、并发修改、集合顺序）。
2. **时区和语言环境。** 单独在 UTC、America/New_York、Asia/Kolkata、UTC+14、UTC−12、一个“此刻快到午夜”的时区，以及 tr-TR、de-DE、ar-SA 语言环境下运行。结果不同的情况必须出现两次才会报告。
3. **整套测试的顺序。** 先用默认顺序，再把其他类都放前面、目标测试放最后，再试随机打乱的顺序，直到目标测试挂掉（对单独就挂的测试，则是直到它能通过）。同一个顺序必须两次结果一致。
4. **最小的元凶。** 用 [delta debugging](https://www.st.cs.uni-saarland.de/dd/)（ddmin）把之前跑过的测试缩成仍能让它挂的最小集合，保持原有顺序，然后再跑一遍确认。
5. **泄漏了什么。** 在目标测试开始前的一刻，一个小 Java agent 会记录项目自身类的静态字段、系统属性、默认时区和语言、存活线程、工作目录下的文件——单独运行一次、在元凶之后运行一次，每种情况各在两个独立 JVM 里记录。只报告两次都一致的差异，所以计数器、时间戳之类不会混进来。它只读取已经初始化的类（向 JVM 确认过），不会提前触发任何静态初始化代码。
6. **清理者。** 找出放在元凶和目标测试之间、能让目标测试重新通过的测试。

JUnit 会把一个测试类当作一个整体运行，所以“顺序”是由类块组成的序列。flake-hunter 装上自己的类排序器和方法排序器来精确控制顺序，并核对实际运行的顺序。

## 给 AI 编程助手用（MCP）

AI 助手遇到不稳定测试，通常的做法是重跑或者加重试。有了这个服务器，它可以先查清到底哪里错了。在 Claude Code、Claude Desktop、Cursor 或任何 MCP 客户端里加入：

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

| 工具 | 作用 |
|---|---|
| `diagnose_flaky_test` | 对一个测试做上面全部的诊断，返回 Markdown 和结构化 JSON。 |
| `scan_test_order` | 用多种顺序跑整套测试，列出和顺序有关的测试。 |
| `run_tests_in_order` | 按精确顺序运行测试，例如检验修复是否有效。 |
| `list_tests` | 列出测试方法。 |

这些工具会构建项目并运行它的测试，可能要几分钟，因此标记为“非只读”。[`skill/flaky-java-test`](skill/flaky-java-test/SKILL.md) 里的技能说明会告诉 AI 助手什么时候用它们、查到问题后怎么修。

## 和其他工具的比较

| | flake-hunter | [iDFlakies](https://github.com/UT-SE-Research/iDFlakies) | [NonDex](https://github.com/TestingResearchIllinois/NonDex) | Surefire `rerunFailingTestsCount` / Gradle test-retry |
|---|---|---|---|---|
| 找出污染你的测试 | 能，最小集合 | 能 | 不能 | 不能 |
| 说明泄漏了什么状态 | 能 | 不能 | 不能 | 不能 |
| 时区和语言环境敏感 | 能 | 不能 | 不能 | 不能 |
| 依赖 HashMap/HashSet 的遍历顺序 | 不能（请用 NonDex） | 不能 | 能 | 不能 |
| 需要改构建配置 | 不需要 | 在 pom / build.gradle 里加插件 | 插件 | 配置 |

“污染者 / 受害者 / 清理者”这些思路来自 iDFlakies 和 iFixFlakies 背后的研究；对于 JUnit 4 测试套件和跨多个项目的研究，它们仍然是更好的选择。NonDex 和本工具互补：它专门找依赖哈希集合遍历顺序的测试。

## 局限

- 顺序控制针对 JUnit Jupiter（JUnit 5.8 及以上，以及 JUnit 6）。通过 Vintage 引擎运行的 JUnit 4 测试会运行并报告结果，但类内部的顺序由 JUnit 4 决定。
- 自带 `@TestMethodOrder` 的类会保持它自己的顺序；flake-hunter 报告的是实际运行的顺序。
- 只比较项目自身类的静态字段，不包括第三方库（比如日志框架或 Spring 的缓存）。如果找到了元凶却看不到差异，报告会提示还可能在哪里。
- 时间相关的问题只通过时区来探测，不会伪造系统时钟。
- 诊断时测试按顺序串行运行；`junit-platform.properties` 里配置的并行执行会被关闭。
- Maven 项目会从有效 POM 里读取 Surefire 的 `argLine`、`systemPropertyVariables`、`environmentVariables`、`includes`/`excludes` 和 `groups`（像 JaCoCo agent 那样延迟绑定的 `@{...}` 会被略过）；Gradle 项目会读取 `test` 任务的 `systemProperties`、`jvmArgs` 和 JUnit 标签。CI 上另外传给测试 JVM 的东西，请用 `--jvm-arg` 补上。

## 许可证

MIT。本项目在 AI 编程助手的帮助下编写；这里描述的行为都由测试套件覆盖，测试会在真实的 JVM 里运行真实的 JUnit 测试。
