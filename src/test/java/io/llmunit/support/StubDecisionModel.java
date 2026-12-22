package io.llmunit.support;

import org.springframework.ai.decision.DecisionModel;
import org.springframework.ai.decision.DecisionPrompt;
import org.springframework.ai.decision.DecisionResponse;
import org.springframework.ai.decision.DecisionResponseMetadata;
import org.springframework.ai.decision.answer.YesNoAnswer;

/**
 * Test double for Spring AI {@link DecisionModel} that returns a fixed yes-probability.
 */
public final class StubDecisionModel implements DecisionModel {

    private final double probabilityYes;
    private DecisionPrompt lastPrompt;

    public StubDecisionModel(double probabilityYes) {
        this.probabilityYes = probabilityYes;
    }

    @Override
    public DecisionResponse call(DecisionPrompt prompt) {
        this.lastPrompt = prompt;
        String questionName = prompt.getQuestions().keySet().iterator().next();
        YesNoAnswer answer = YesNoAnswer.builder().probability(probabilityYes).build();
        return DecisionResponse.builder(prompt)
            .answer(questionName, answer)
            .metadata(DecisionResponseMetadata.builder().id("test-id").model("test-decision").build())
            .build();
    }

    public DecisionPrompt lastPrompt() {
        return lastPrompt;
    }
}
