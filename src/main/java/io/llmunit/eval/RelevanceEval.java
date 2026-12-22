package io.llmunit.eval;

import io.llmunit.core.Eval;
import io.llmunit.core.EvalInput;
import io.llmunit.core.EvalResult;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.decision.question.YesNoQuestion;

/**
 * Eval that scores how relevant the response is to the query and the provided grounding context.
 * The judge prompt and verdict are reported in the result feedback.
 *
 * <p>Backed by a Decision model when constructed with a decision {@link LLMJudge} (preferred),
 * or by a chat-model judge when constructed with a {@link ChatClient.Builder}.
 *
 * @see <a href="https://docs.spring.io/spring-ai/reference/api/decision.html">Spring AI decision models</a>
 */
public class RelevanceEval implements Eval {

    private static final String NAME = "relevance";
    private static final double DEFAULT_THRESHOLD = 0.5;

    private final Eval delegate;

    public RelevanceEval(ChatClient.Builder builder) {
        this(builder, DEFAULT_THRESHOLD);
    }

    public RelevanceEval(ChatClient.Builder builder, double threshold) {
        this(LLMJudge.using(builder), threshold);
    }

    public RelevanceEval(LLMJudge judge) {
        this(judge, DEFAULT_THRESHOLD);
    }

    public RelevanceEval(LLMJudge judge, double threshold) {
        if (judge.isDecision()) {
            this.delegate = new DecisionModelEval(NAME, threshold, judge.decisionModel(), false, RelevanceEval::question);
        } else {
            this.delegate = new SpringAIEvalDelegate(NAME, threshold, new RelevanceJudgeEvaluator(judge.builder()));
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
            .text("Is the response for the query in line with the provided context information?")
            .whenYes("The response addresses the query and is grounded in the provided context")
            .whenNo("The response is not grounded in the provided context or does not address the query")
            .build();
    }
}
