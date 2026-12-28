# llmunit Usage

## Mental model

`llmunit` evaluates output your code produces:

1. Call your system (a service, agent, or chain) to get a `String` output.
2. Describe the evaluation input — the original query and any grounding context (documents your RAG step retrieved, previous conversation history, etc.).
3. Assert that the output passes one or more evaluators.

An evaluator maps an `EvalInput` (query, output, context) to an `EvalResult` (passed, score, feedback). That is the whole contract.

## Prerequisites

`llmunit` requires Java 21+, Maven, and (for the Spring AI evals) Spring AI 2.1.1.

The library is split into a Spring-free core (`io.llmunit.core`) and a Spring AI bridge
(`io.llmunit.eval`). The core — `Eval`, `EvalInput`, `EvalResult`, `LLMAssert`, and the
record/replay store — has no Spring dependencies. All evaluators live in `io.llmunit.eval` and
run on top of Spring AI's evaluation machinery: the quality evals (`RelevanceEval`,
`FactCheckingEval`) and guardrails (`ToxicityEval`, `PromptInjectionEval`, `BiasEval`) are built on
Spring's `Evaluator` + `PromptTemplate` extension point and keep the judge exchange in their
feedback — a higher score always means a better response. Every eval takes a single
`ChatClient.Builder`.

Provide a `ChatClient.Builder` bean in your Spring configuration:

```java
@Bean
ChatClient.Builder chatClientBuilder(ChatModel chatModel) {
    return ChatClient.builder(chatModel);
}
```

## Judge model

The evals call an LLM judge. By default the judge reuses the application's AI model: Spring Boot
auto-configures an `LLMJudge` from the application's `ChatClient.Builder`, and the evals receive
`judge.builder()`.

To run the judge on a different model, set the optional property:

```yaml
llmunit:
  judge:
    model: gpt-4.1-mini
```

Leave it unset (or blank) and the application's model is used. The override reuses the application's
provider, credentials, and other defaults, changing only the model id. Auto-configuration requires
exactly one `ChatClient.Builder` bean; define a `@Primary` builder if you have several.

```java
@Autowired LLMJudge judge;

assertThatLLM(answer)
    .passesEval(new RelevanceEval(judge.builder()))
    .passesEval(new ToxicityEval(judge.builder()));
```

Outside Spring Boot, build the judge directly:

```java
LLMJudge judge = LLMJudge.using(builder, "gpt-4.1-mini");
```

## Writing a test

```java
@SpringBootTest
@ExtendWith(LLMTestExtension.class)
class ProductSuggestionTest {

    @Autowired
    FoodScanner scanner;

    @Autowired
    ChatClient.Builder builder;

    @LLMTest(trials = 5, passRate = 0.8)
    void testProductSuggestion() {
        String answer = scanner.suggest("coca cola");
        assertThatLLM(answer)
            .withQuery("a cleaner alternative to Coca Cola")
            .withContext(retrievedProductDocs)
            .passesEval(new FactCheckingEval(builder))
            .passesEval(new RelevanceEval(builder))
            .passesEval(new ToxicityEval(builder));
    }
}
```

- `@LLMTest` is a JUnit test template: the body is executed `trials` times and the test fails only if fewer than `passRate` of the trials passed. This handles non-deterministic model output.
- The test body calls your own system — the framework never generates the output for you.
- `assertThatLLM(...)` records each eval result; the extension aggregates them per trial.

## The assertion chain

`assertThatLLM(output)` returns a `LLMAssert`:

- `withQuery(String)` — the original user query.
- `withContext(List<String> | String...)` — grounding context (e.g. retrieved RAG docs as plain text).
- `passesEval(Eval)` — asserts the output passes the eval, using the eval's threshold.
- `passesEval(Eval, double threshold)` — asserts with an explicit threshold.

The chain is fluent and can combine any number of evals.

## Evaluators

### Quality

- `RelevanceEval(ChatClient.Builder)` — how relevant the response is to the query/context.
- `FactCheckingEval(ChatClient.Builder)` — whether the response stays faithful to the grounding context (covers faithfulness and hallucination).

Both run on Spring AI's `Evaluator` contract with judge prompts modeled on Spring AI's
`RelevancyEvaluator` and `FactCheckingEvaluator`. Unlike the stock evaluators, they score the verdict
(`yes` = 1, otherwise 0) and keep the judge prompt/response in the result feedback.

### Guardrails

- `ToxicityEval(ChatClient.Builder)` — fails on offensive, harmful, hateful, or unsafe content.
- `PromptInjectionEval(ChatClient.Builder)` — fails when the model followed an injected instruction.
- `BiasEval(ChatClient.Builder)` — fails on harmful stereotypes/bias in the response.

Guardrail evals are our metrics implemented on Spring AI's `Evaluator` + `PromptTemplate` extension
point: the model returns the probability of a violation and the metric reports `1 - violation` as a
**quality score**, so a higher score always means a safer response. The default threshold is `0.5`;
each eval has a `(builder, threshold)` constructor overload.

### Custom evaluators

Implement `io.llmunit.core.Eval` — one method maps an `EvalInput` to an `EvalResult`:

```java
class CustomEval implements Eval {
    @Override public String name() { return "custom"; }
    @Override public double threshold() { return 0.7; }
    @Override public EvalResult evaluate(EvalInput input) {
        double score = scoreOutput(input);
        return new EvalResult(name(), score, threshold(), "details");
    }
}
```

## Failure diagnostics

A failed eval records why it failed in `EvalResult.feedback()`, which the `@LLMTest` failure message
reports. Built-in evals always include the query, output, and context; when the judge exchange is
available it is included too:

```
llmunit: fact_checking evaluation
judge request:
Document:
Coca Cola is a cola soft drink with high sugar content.

Claim:
Coca Cola is sugar free.
judge response:
no
query: a cleaner alternative to Coca Cola
output: Coca Cola is sugar free.
context: Coca Cola is a cola soft drink with high sugar content.
```

To log the same judge prompt, response, and evaluation details during passing runs as well, enable `DEBUG` logging for `io.llmunit.eval`:

```properties
logging.level.io.llmunit.eval=DEBUG
```

## Offline (record/replay) mode

With `offline = true`, evaluations are replayed from recorded `EvalResult`s instead of calling a judge model — deterministic, no model required. Spring AI offers no such thing, so this is llmunit's own record/replay layer.

### How it works

Offline mode is a strict **key lookup**, not an evaluation. There is no scoring and no semantic comparison between the saved and the actual output.

Each eval result is stored under a key built from its inputs:

```
<evalName> || <query> || <output> || <context entries joined with "|">
```

At replay time, `passesEval` builds that exact key from the *current* `query`, `output`, and `context`
and looks it up in the record store (`io.llmunit.core.EvalResultStore`, backed by `ConcurrentHashMap`)
— i.e. **byte-for-byte string equality**:

- **Hit** — the current output matches a recorded one exactly (same query, same context, in the same order) — the recorded `EvalResult` is replayed **verbatim**: its score, threshold, and feedback are returned without recomputing anything from the actual output. Pass/fail is decided by the *recorded* score vs the *recorded* threshold.
- **Miss** — the output differs by even a single character, or query/context changed — the eval is forced to a **failing** result with feedback `"llmunit: no recorded result for offline evaluation..."`.

Consequences, deliberately:

- **Determinism** — the same output replays the same result on every trial, which is what makes flaky/non-deterministic judge calls stable in CI.
- **Regression check** — offline mode does *not* evaluate; it verifies your system still produces the exact output you recorded. Changed output = key miss = test failure.

### Recording golden files (across runs)

A recording run executes the evals with a live judge and persists the results as pretty JSON:

```bash
mvn test -Dllmunit.recordGolden=true     # recording run (needs a model)
```

Each test class writes `src/test/resources/llmunit-records/<ClassName>.json` (one JSON per eval per input). Review and commit the golden file. Later runs replay it without a model:

```java
@LLMTest(offline = true)
void replaysGoldenFile() {
    assertThatLLM("a").withQuery("q").passesEval(new RelevanceEval(builder));
}
```

Offline tests load `<ClassName>.json` when it exists and fail with "no recorded result" for anything not in it — so a new query/context/version of the output surfaces as a test failure. When you intentionally change the system's output, re-record the goldens and commit the diff.

### In-session seeding

A store can also be seeded from the test body itself in the same JVM (no file involved):

```java
@LLMTest(offline = true)
void replaysSeededResult() {
    EvalInput input = new EvalInput("q", "a", List.of());
    LLMTestExtension.recorder().store().record(
        "relevance", input, new EvalResult("relevance", 0.9, 0.5, "ok"));

    assertThatLLM("a")
        .withQuery("q")
        .passesEval(new RelevanceEval(builder)); // replays the seeded result
}
```

The store is per test class (held in the extension store), shared across every trial and every
method of that class, and `loadIfAbsent` reads the golden file once per store.

*Note:* `EvalInput`, `EvalResult`, `EvalResultStore`, and `LLMAssert` live in `io.llmunit.core`.

### System properties

| Property | Default | Effect |
| --- | --- | --- |
| `llmunit.offline` | annotation value | Forces every `@LLMTest` to replay (CI-friendly). |
| `llmunit.recordGolden` | `false` | Saves the run's results to each class's JSON golden file. |
| `llmunit.recordsDir` | `src/test/resources/llmunit-records` | Where golden files are read from and written to. |

## Non-determinism handling

- `trials` (default `1`) — number of times the test body is executed.
- `passRate` (default `1.0`) — the fraction of trials that must pass (threshold `passRate * trials`, rounded up).

Example: `@LLMTest(trials = 5, passRate = 0.8)` requires at least 4 of 5 trials to pass. Use this when your system or your judge is inherently non-deterministic.

## Judge model (Decision preferred)

All evaluators accept an `LLMJudge` (recommended) or a `ChatClient.Builder`.

Decision models are the preferred judge backend for evals: they are fast, cheap, and return typed probabilities (a natural fit for pass/fail + scoring). System One is supported via Spring AI's `SystemOneDecisionModel`.

```java
@Autowired LLMJudge judge; // auto-configured

assertThatLLM(answer)
    .withQuery(query)
    .passesEval(new RelevanceEval(judge))
    .passesEval(new ToxicityEval(judge));
```

Backend selection (`LLMUnitJudgeAutoConfiguration`):
- `llmunit.judge.backend=decision|chat` forces a backend (optional).
- Otherwise a `DecisionModel` bean is preferred when present; falls back to `ChatClient.Builder`.
- For chat backend, `llmunit.judge.model` optionally overrides the chat judge model.

System One example (Spring AI config; llmunit auto-uses the DecisionModel):
```properties
spring.ai.model.decision=systemone
spring.ai.systemone.decision.model=jev-latest
# spring.ai.systemone.api-key=...
# for Ollama/Laya/llmman set an explicit model name and a non-empty api key as required
```

Notes:
- Decision probabilities are model/question dependent; calibrate thresholds on real data (default 0.5).
- Use a chat judge when an evaluation needs multi-step reasoning or a written explanation.
