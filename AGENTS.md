# AGENTS.md

Guidance for AI agents working in this repository.

## Project

`llmunit` is a Java library for unit testing LLMs, built on JUnit Jupiter and Spring AI. The full spec lives in `PRODUCT.md`; docs for the current code are in `README.md` and `USAGE.md`.

- Java 21, Maven build (`pom.xml`), Spring AI BOM 2.1.1, JUnit Jupiter API 6.1.1.
- Package root: `io.llmunit`.
- The library is split into a **Spring-free core** (`io.llmunit.core`) and a **Spring AI bridge**
  (`io.llmunit.eval`). Only `io.llmunit.eval` may import `org.springframework.*`. Core classes must
  never depend on Spring; `SpringAIEval` is the single connector.

## Mental model

`llmunit` evaluates output the user's code produces. The user calls their own system to get a `String`, then asserts it via:

```java
assertThatLLM(output)
    .withQuery(query)
    .withContext(documents) // List<String>
    .passesEval(new RelevanceEval(chatClientBuilder))
    .passesEval(new ToxicityEval(chatClientBuilder));
```

An `Eval` maps `EvalInput(query, output, context)` → `EvalResult(passed, score, feedback)`. That is the whole contract.

## Build commands

```bash
mvn test        # compile + run tests
mvn -q test     # quiet (preferred)
mvn clean install
```

- The Maven wrapper (`./mvnw`) is self-contained: it downloads the wrapper jar and Maven distribution on first use.
- Tests are JUnit Jupiter. They must pass without a live model: `JudgeEvalTest` uses a stub
  `ChatModel` (`src/test/java/io/llmunit/support/StubChatModel`), and the offline tests
  (`LLMAssertOfflineTest`, `OfflineFileReplayTest`, `RecordGoldenTest`, `AppTest`) seed or
  replay recorded results.

## Conventions

- Public names use the `LLM` prefix, never the old `LLMUnit` or `Metric` names:
  `@LLMTest`, `LLMTestExtension`, `LLMTestFilter`, `assertThatLLM`, `Eval`/`EvalInput`/`EvalResult`.
- `@LLMTest` is a meta-annotation: `@TestTemplate` + `@ExtendWith(LLMTestExtension.class)` with
  `trials` (int, default 1) and `passRate` (double, default 1.0).
- `@TestTemplate` was chosen because JUnit 6 forbids re-invoking `InvocationInterceptor.invocation.proceed()`
  more than once. Trials are separate template invocations; the extension aggregates pass/fail per trial
  in `TrialStats` (class-scoped store) and fails from the last invocation's `afterEach`.
- The extension holds no static mutable state: the `EvalResultStore` is per test class (extension
  store), and the current `TrialRecorder` is a `ThreadLocal` cleared per invocation.
- `LLMTestExtension.recorder()` returns the current trial's `TrialRecorder` (store + offline flag +
  collected results) inside an `@LLMTest` body; `LLMAssert` records each eval result there.
- `passesEval` never throws inside a trial (results are recorded); pass/fail decisions happen in the
  extension's aggregation.
- Offline mode (`offline=true`): replay `EvalResult`s keyed by `EvalResultStore.key(name, EvalInput)`;
  a lookup miss produces a failing result with a "no recorded result" message. Records can be
  persisted/replayed as JSON golden files. System properties: `llmunit.offline` (force replay),
  `llmunit.recordGolden` (save run results as pretty JSON), `llmunit.recordsDir` (default
  `src/test/resources/llmunit-records`, file per class `<ClassName>.json`). `EvalResultStore` is
  backed by Jackson 3 (`tools.jackson`, via Jackson 3.1.4 pulled in by spring-ai); records are Java
  `record`s (`RecordedEvaluation`), so the Maven compiler must set `<release>21</release>`.
- Guardrail metrics (toxicity, prompt-injection, bias) reuse Spring AI's `Evaluator` extension point:
  `ViolationEvaluator` is a custom Spring `Evaluator` that prompts the model (via Spring's
  `PromptTemplate`) for a violation probability in [0,1] and reports `1 - violation` as the quality
  score, so higher is always better.
- `assert` is a Java keyword — the assertion class is `io.llmunit.core.LLMAssert` (NOT an `assert` package).

## Key API facts (Spring AI 2.1.1)

- Maven must declare the jupiter-api transitives explicitly:
  `opentest4j` and `junit-platform-commons` (both `provided`), plus `junit-jupiter-engine` (`test`).
- `maven-compiler-plugin` must set `<parameters>true</parameters>` so parameter names are available at runtime.
- `ChatClient` has no `.content()` in 2.0 — extract text via
  `...call().chatClientResponse().chatResponse().getResult().getOutput().getText()`.
- Build `ChatClient.Builder` with `ChatClient.builder(ChatModel)`.
- `Document(String)` lives in `spring-ai-commons` (`org.springframework.ai.document.Document`).
- Spring AI evals: `org.springframework.ai.chat.evaluation.{RelevancyEvaluator, FactCheckingEvaluator}`;
  `RelevancyEvaluator(ChatClient.Builder)`, `FactCheckingEvaluator.forBespokeMinicheck(ChatClient.Builder)`.
  In 2.0 the stock `FactCheckingEvaluator` uses the 3-arg `EvaluationResponse` (score `0`) and both
  stock evaluators return empty feedback, so llmunit uses `VerdictJudgeEvaluator` subclasses
  (`FactCheckingJudgeEvaluator`, `RelevanceJudgeEvaluator`) with the same prompts, a 1/0 score, and
  `llmunit.judgeRequest`/`llmunit.judgeResponse` metadata rendered by `SpringAIEval` in feedback.
- `EvaluationRequest(String, List<Document>, String)`, `EvaluationResponse(boolean, float, String, Map)`.
- In 2.0 there is no `AiMessage`; assistant output is built with `AssistantMessage.builder().content(...)`
  wrapped in `Generation`, then `ChatResponse(List<Generation>)` (see `StubChatModel`).
- A stub `ChatModel` only needs to implement `call(Prompt)`; every other method has a default in 2.0.
- `LLMJudge` reuses the application's `ChatClient.Builder`; `llmunit.judge.model` optionally overrides
  the model via `builder.clone().defaultOptions(ChatOptions.builder().model(...))`, preserving the
  provider and credentials. When unset/blank it delegates to the app builder unchanged.
- Spring Boot autoconfiguration lives in `io.llmunit.eval.LLMUnitJudgeAutoConfiguration`, registered in
  `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`; it is backed by
  the optional `spring-boot-autoconfigure` dependency and requires a single `ChatClient.Builder` bean.

## Source layout

- `annotations/` — `@LLMTest` (`trials`, `passRate`, `offline`).
- `core/` — Spring-free plumbing: `Eval` (contract), `EvalInput` (context as `List<String>`),
  `EvalResult`, `EvalResultStore` + `RecordedEvaluation` (per-class record/replay store, Jackson 3
  JSON), `LLMAssert` (the fluent `assertThatLLM(...)` chain).
- `eval/` — the only Spring AI bridge, hosting every eval + its Spring `Evaluator` wiring:
  `SpringAIEval` (implements `Eval`, wraps an `Evaluator`, static `toDocuments(List<String>)`/`toTexts(...)`,
  adds failure diagnostics, logs `details` at SLF4J `DEBUG`), `VerdictJudgeEvaluator` + `RelevanceEval`/`FactCheckingEval`
  (judge verdict evals that keep the exchange in feedback), `ViolationEvaluator` + the guardrail
  metrics `ToxicityEval`, `PromptInjectionEval`, `BiasEval`. All take a `ChatClient.Builder`.
  `LLMJudge` (optional judge-model override) and `LLMUnitJudgeAutoConfiguration` also live here.
- `extension/` — `LLMTestExtension` (test template provider + trial aggregation), `LLMTestFilter`.
- `examples/food-scanner/` — standalone Spring Boot 4.1 project demonstrating `@SpringBootTest`
  usage; NOT part of the reactor. Build it with `mvn -q install` at the root first, then
  `mvn test` inside `examples/food-scanner`.

## Rules

- Never introduce comments unless asked.
- Match existing code style (small classes, accessor-style methods like `query()`/`withContext(...)`).
- No secrets or API keys in code or docs.