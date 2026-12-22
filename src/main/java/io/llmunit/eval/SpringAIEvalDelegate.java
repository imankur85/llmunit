package io.llmunit.eval;

import org.springframework.ai.evaluation.Evaluator;

final class SpringAIEvalDelegate extends SpringAIEval {

    SpringAIEvalDelegate(String name, double threshold, Evaluator evaluator) {
        super(name, threshold, evaluator);
    }
}
