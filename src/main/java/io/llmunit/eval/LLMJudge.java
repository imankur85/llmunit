package io.llmunit.eval;

import java.util.Objects;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.decision.DecisionModel;

/**
 * The evaluator ("judge") model used by llmunit evals.
 *
 * <p>A judge can be backed by either a {@link DecisionModel} (preferred for evals: fast, cheap,
 * typed probabilities) or a {@link ChatClient.Builder} (chat-model judge, useful when an
 * evaluation needs reasoning or an explanation). The judge reuses the application's configured
 * model/provider and credentials.
 *
 * <p>Set {@value #MODEL_PROPERTY} to run a chat-backed judge on a different model. When the
 * property is absent or blank the application's model is used unchanged.
 *
 * @see <a href="https://docs.spring.io/spring-ai/reference/api/decision.html">Spring AI decision models</a>
 * @see <a href="https://docs.spring.io/spring-ai/docs/2.1.1/api/org/springframework/ai/chat/client/ChatClient.Builder.html">ChatClient.Builder</a>
 */
public final class LLMJudge {

    public static final String MODEL_PROPERTY = "llmunit.judge.model";
    public static final String BACKEND_PROPERTY = "llmunit.judge.backend";
    public static final String BACKEND_DECISION = "decision";
    public static final String BACKEND_CHAT = "chat";

    private final ChatClient.Builder builder;
    private final DecisionModel decisionModel;

    private LLMJudge(ChatClient.Builder builder, DecisionModel decisionModel) {
        this.builder = builder;
        this.decisionModel = decisionModel;
    }

    /** Wraps the application's builder without changing the model (chat-backed judge). */
    public static LLMJudge using(ChatClient.Builder appBuilder) {
        return new LLMJudge(Objects.requireNonNull(appBuilder, "appBuilder"), null);
    }

    /** Wraps the application's builder, overriding the model when {@code model} is not blank (chat-backed judge). */
    public static LLMJudge using(ChatClient.Builder appBuilder, String model) {
        Objects.requireNonNull(appBuilder, "appBuilder");
        if (model == null || model.isBlank()) {
            return new LLMJudge(appBuilder, null);
        }
        ChatClient.Builder judge = appBuilder.clone()
            .defaultOptions(ChatOptions.builder().model(model.trim()));
        return new LLMJudge(judge, null);
    }

    /** Wraps a Spring AI {@link DecisionModel} (preferred decision-backed judge, e.g. System One). */
    public static LLMJudge using(DecisionModel decisionModel) {
        return new LLMJudge(null, Objects.requireNonNull(decisionModel, "decisionModel"));
    }

    /** Returns the chat judge builder. Only available for a chat-backed judge. */
    public ChatClient.Builder builder() {
        if (builder == null) {
            throw new IllegalStateException("llmunit: this judge is backed by a DecisionModel, not a ChatClient.Builder");
        }
        return builder;
    }

    public boolean isDecision() {
        return decisionModel != null;
    }

    DecisionModel decisionModel() {
        if (decisionModel == null) {
            throw new IllegalStateException("llmunit: this judge is backed by a ChatClient.Builder, not a DecisionModel");
        }
        return decisionModel;
    }
}
