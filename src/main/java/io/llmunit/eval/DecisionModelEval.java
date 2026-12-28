package io.llmunit.eval;

import io.llmunit.core.Eval;
import io.llmunit.core.EvalInput;
import io.llmunit.core.EvalResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.decision.DecisionModel;
import org.springframework.ai.decision.DecisionPrompt;
import org.springframework.ai.decision.DecisionResponse;
import org.springframework.ai.decision.answer.DecisionAnswer;
import org.springframework.ai.decision.answer.RefusalAnswer;
import org.springframework.ai.decision.answer.YesNoAnswer;
import org.springframework.ai.decision.input.DecisionInput;
import org.springframework.ai.decision.question.YesNoQuestion;

/**
 * Package-private decision-backed {@link Eval}. It asks a {@link DecisionModel} a typed
 * yes/no question and maps the probability to an {@link EvalResult}. Used by the built-in
 * evals when an {@link LLMJudge} is backed by a DecisionModel (preferred).
 */
final class DecisionModelEval implements Eval {

    private static final Logger log = LoggerFactory.getLogger(DecisionModelEval.class);

    static final String QUESTION_NAME = "verdict";

    private final String name;
    private final double threshold;
    private final DecisionModel model;
    private final boolean violationQuestion;
    private final QuestionFactory questionFactory;

    @FunctionalInterface
    interface QuestionFactory {
        YesNoQuestion create(EvalInput input);
    }

    DecisionModelEval(String name, double threshold, DecisionModel model, boolean violationQuestion,
            QuestionFactory questionFactory) {
        this.name = name == null ? "" : name;
        this.threshold = threshold;
        this.model = model;
        this.violationQuestion = violationQuestion;
        this.questionFactory = questionFactory;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public double threshold() {
        return threshold;
    }

    @Override
    public EvalResult evaluate(EvalInput input) {
        YesNoQuestion question = questionFactory.create(input);
        String inputText = renderInput(input);
        DecisionPrompt prompt = DecisionPrompt.builder()
            .input(DecisionInput.text(inputText))
            .question(QUESTION_NAME, question)
            .build();
        try {
            DecisionResponse response = model.call(prompt);
            return toResult(input, question, inputText, response);
        } catch (RuntimeException e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return new EvalResult(name, 0.0, threshold,
                details(input, question, inputText, "error: " + message, "decision call failed"));
        }
    }

    private EvalResult toResult(EvalInput input, YesNoQuestion question, String inputText,
            DecisionResponse response) {
        DecisionAnswer answer = response.getAnswers() == null ? null : response.getAnswers().get(QUESTION_NAME);
        if (answer == null) {
            return new EvalResult(name, 0.0, threshold,
                details(input, question, inputText, "no answer returned", responseMetadata(response)));
        }
        if (answer instanceof RefusalAnswer refusal) {
            String reason = refusal.getReason() == null ? "" : refusal.getReason();
            return new EvalResult(name, 0.0, threshold,
                details(input, question, inputText, "refused: " + reason, responseMetadata(response)));
        }
        if (!(answer instanceof YesNoAnswer yesNo)) {
            return new EvalResult(name, 0.0, threshold,
                details(input, question, inputText,
                    "unexpected answer type: " + answer.getClass().getSimpleName(), responseMetadata(response)));
        }
        double probabilityYes = clamp(yesNo.getProbability());
        double score = violationQuestion ? (1.0 - probabilityYes) : probabilityYes;
        String verdict = "yesProbability=" + format(probabilityYes) + ", isYes=" + yesNo.isYes()
            + (violationQuestion ? ", qualityScore=" + format(score) : "");
        return new EvalResult(name, score, threshold,
            details(input, question, inputText, verdict, responseMetadata(response)));
    }

    private String details(EvalInput input, YesNoQuestion question, String inputText, String verdict,
            String responseMeta) {
        String line = System.lineSeparator();
        StringBuilder sb = new StringBuilder("llmunit: ").append(name).append(" evaluation (decision)");
        sb.append(line).append("judge question: ").append(text(question.getText()));
        if (question.getWhenYes() != null && !question.getWhenYes().isBlank()) {
            sb.append(line).append("whenYes: ").append(question.getWhenYes());
        }
        if (question.getWhenNo() != null && !question.getWhenNo().isBlank()) {
            sb.append(line).append("whenNo: ").append(question.getWhenNo());
        }
        sb.append(line).append("judge input:").append(line).append(text(inputText));
        sb.append(line).append("judge response: ").append(text(verdict));
        if (responseMeta != null && !responseMeta.isBlank()) {
            sb.append(line).append("judge metadata: ").append(responseMeta);
        }
        sb.append(line).append("query: ").append(text(input.query()));
        sb.append(line).append("output: ").append(text(input.output()));
        sb.append(line).append("context: ").append(input.context());
        String result = sb.toString();
        if (log.isDebugEnabled()) {
            log.debug("{}", result);
        }
        return result;
    }

    static String renderInput(EvalInput input) {
        String line = System.lineSeparator();
        StringBuilder sb = new StringBuilder();
        sb.append("Query:").append(line).append(text(input.query())).append(line);
        sb.append("Response:").append(line).append(text(input.output())).append(line);
        sb.append("Context:").append(line).append(String.join(line, input.context()));
        return sb.toString();
    }

    private static String responseMetadata(DecisionResponse response) {
        if (response == null || response.getMetadata() == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        String id = response.getMetadata().getId();
        String model = response.getMetadata().getModel();
        if (id != null && !id.isBlank()) {
            sb.append("id=").append(id);
        }
        if (model != null && !model.isBlank()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append("model=").append(model);
        }
        return sb.toString();
    }

    private static double clamp(double value) {
        if (Double.isNaN(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static String format(double value) {
        return String.format(java.util.Locale.ROOT, "%.4f", value);
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }
}
