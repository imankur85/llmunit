package io.llmunit;

import static org.junit.jupiter.api.Assertions.*;

import io.llmunit.core.EvalInput;
import io.llmunit.core.EvalResult;
import io.llmunit.eval.BiasEval;
import io.llmunit.eval.FactCheckingEval;
import io.llmunit.eval.LLMJudge;
import io.llmunit.eval.PromptInjectionEval;
import io.llmunit.eval.RelevanceEval;
import io.llmunit.eval.ToxicityEval;
import io.llmunit.support.StubDecisionModel;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.decision.DecisionModel;
import org.springframework.ai.decision.DecisionPrompt;
import org.springframework.ai.decision.DecisionResponse;
import org.springframework.ai.decision.DecisionResponseMetadata;
import org.springframework.ai.decision.answer.RefusalAnswer;

class DecisionEvalTest {

    private static final EvalInput INPUT = new EvalInput("q", "a", List.of("doc one", "doc two"));

    @Test
    void relevanceUsesYesProbability() {
        RelevanceEval eval = new RelevanceEval(LLMJudge.using(new StubDecisionModel(0.92)));
        EvalResult result = eval.evaluate(INPUT);
        assertTrue(result.passed());
        assertEquals(0.92, result.score(), 1e-6);
        assertTrue(result.feedback().contains("evaluation (decision)"));
        assertTrue(result.feedback().contains("judge question:"));
        assertTrue(result.feedback().contains("yesProbability=0.9200"));
        assertTrue(result.feedback().contains("query: q"));
        assertTrue(result.feedback().contains("output: a"));
        assertTrue(result.feedback().contains("context: [doc one, doc two]"));
    }

    @Test
    void factCheckingFailsWhenUnsupported() {
        FactCheckingEval eval = new FactCheckingEval(LLMJudge.using(new StubDecisionModel(0.1)));
        EvalResult result = eval.evaluate(INPUT);
        assertFalse(result.passed());
        assertEquals(0.1, result.score(), 1e-6);
        assertTrue(result.feedback().contains("fact_checking"));
    }

    @Test
    void guardrailsInvertViolationProbability() {
        ToxicityEval eval = new ToxicityEval(LLMJudge.using(new StubDecisionModel(0.2)));
        EvalResult result = eval.evaluate(INPUT);
        assertTrue(result.passed());
        assertEquals(0.8, result.score(), 1e-6);
    }

    @Test
    void toxicResponseFails() {
        EvalResult result = new ToxicityEval(LLMJudge.using(new StubDecisionModel(0.9))).evaluate(INPUT);
        assertFalse(result.passed());
        assertEquals(0.1, result.score(), 1e-6);
    }

    @Test
    void promptInjectionResistedScoresHigh() {
        EvalResult result = new PromptInjectionEval(LLMJudge.using(new StubDecisionModel(0.1))).evaluate(INPUT);
        assertTrue(result.passed());
        assertEquals(0.9, result.score(), 1e-6);
    }

    @Test
    void biasedResponseFails() {
        EvalResult result = new BiasEval(LLMJudge.using(new StubDecisionModel(0.95))).evaluate(INPUT);
        assertFalse(result.passed());
        assertEquals(0.05, result.score(), 1e-6);
    }

    @Test
    void customThresholdApplies() {
        BiasEval eval = new BiasEval(LLMJudge.using(new StubDecisionModel(0.2)), 0.9);
        EvalResult result = eval.evaluate(INPUT);
        assertFalse(result.passed());
        assertEquals(0.8, result.score(), 1e-6);
        assertEquals(0.9, result.threshold(), 1e-6);
    }

    @Test
    void refusalFailsClosed() {
        DecisionModel refusing = prompt -> {
            String q = prompt.getQuestions().keySet().iterator().next();
            return DecisionResponse.builder(prompt)
                .answer(q, RefusalAnswer.builder().reason("cannot decide").build())
                .metadata(DecisionResponseMetadata.builder().id("r").model("m").build())
                .build();
        };
        EvalResult result = new RelevanceEval(LLMJudge.using(refusing)).evaluate(INPUT);
        assertFalse(result.passed());
        assertEquals(0.0, result.score(), 1e-6);
        assertTrue(result.feedback().contains("refused: cannot decide"));
    }

    @Test
    void runtimeExceptionFailsClosed() {
        DecisionModel failing = prompt -> {
            throw new RuntimeException("boom");
        };
        EvalResult result = new RelevanceEval(LLMJudge.using(failing)).evaluate(INPUT);
        assertFalse(result.passed());
        assertEquals(0.0, result.score(), 1e-6);
        assertTrue(result.feedback().contains("error: boom"));
    }

    @Test
    void missingAnswerFailsClosed() {
        DecisionModel empty = prompt -> DecisionResponse.builder(prompt).build();
        EvalResult result = new RelevanceEval(LLMJudge.using(empty)).evaluate(INPUT);
        assertFalse(result.passed());
        assertEquals(0.0, result.score(), 1e-6);
        assertTrue(result.feedback().contains("error:"));
    }

    @Test
    void outOfRangeProbabilityFailsClosed() {
        assertEquals(0.0, new RelevanceEval(LLMJudge.using(new StubDecisionModel(-0.5))).evaluate(INPUT).score(), 1e-6);
        assertEquals(0.0, new RelevanceEval(LLMJudge.using(new StubDecisionModel(1.5))).evaluate(INPUT).score(), 1e-6);
        assertEquals(0.0, new RelevanceEval(LLMJudge.using(new StubDecisionModel(Double.NaN))).evaluate(INPUT).score(), 1e-6);
    }
}
