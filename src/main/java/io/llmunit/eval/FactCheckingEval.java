package io.llmunit.eval;

import io.llmunit.core.Eval;
import io.llmunit.core.EvalInput;
import io.llmunit.core.EvalResult;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.decision.question.YesNoQuestion;

/**
 * Eval that uses fact checking to score whether the response stays faithful to the
 * grounding context (covers faithfulness and hallucination). The judge prompt and verdict are
 * reported in the result feedback.
 *
 * <p>Backed by a Decision model when constructed with a decision {@link LLMJudge} (preferred),
 * or by a chat-model judge when constructed with a {@link ChatClient.Builder}.
 *
 * @see <a href="https://docs.spring.io/spring-ai/reference/api/decision.html">Spring AI decision models</a>
 */
public class FactCheckingEval implements Eval {

    private static final String NAME = "fact_checking";
    private static final double DEFAULT_THRESHOLD = 0.5;

    private final Eval delegate;

    public FactCheckingEval(ChatClient.Builder builder) {
        this(builder, DEFAULT_THRESHOLD);
    }

    public FactCheckingEval(ChatClient.Builder builder, double threshold) {
        this(LLMJudge.using(builder), threshold);
    }

    public FactCheckingEval(LLMJudge judge) {
        this(judge, DEFAULT_THRESHOLD);
    }

    public FactCheckingEval(LLMJudge judge, double threshold) {
        if (judge.isDecision()) {
            this.delegate = new DecisionModelEval(NAME, threshold, judge.decisionModel(), false, FactCheckingEval::question);
        } else {
            this.delegate = new SpringAIEvalDelegate(NAME, threshold, new FactCheckingJudgeEvaluator(judge.builder()));
        }
    }

    @Override
    public String name() {
        return delegate.name();
    }

    @Override
    public double threshold() {
        return delegate.threshold();
    }

    @Override
    public EvalResult evaluate(EvalInput input) {
        return delegate.evaluate(input);
    }

    private static YesNoQuestion question(EvalInput input) {
        return YesNoQuestion.builder()
            .text("Is the claim in the response fully supported by the facts in the provided context document?")
            .whenYes("The claim is supported by the document")
            .whenNo("The claim is not supported by, or contradicts, the document")
            .build();
    }
}
