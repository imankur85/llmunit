package io.llmunit.eval;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.decision.DecisionModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.AnyNestedCondition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.env.Environment;

/**
 * Supplies an {@link LLMJudge} bean.
 *
 * <p>Decision models are preferred for evals (fast, cheap, typed). Selection:
 * <ol>
 *   <li>{@value LLMJudge#BACKEND_PROPERTY} set to {@code decision} or {@code chat} is honored.</li>
 *   <li>Otherwise a {@link DecisionModel} bean is used when present (e.g. System One).</li>
 *   <li>Otherwise a {@link ChatClient.Builder} bean is used.</li>
 * </ol>
 *
 * <p>For a chat-backed judge, {@value LLMJudge#MODEL_PROPERTY} optionally switches the model.
 *
 * @see <a href="https://docs.spring.io/spring-ai/reference/api/decision.html">Spring AI decision models</a>
 */
@AutoConfiguration
@ConditionalOnClass(LLMJudge.class)
public class LLMUnitJudgeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @Conditional(AnyJudgeBackendPresent.class)
    public LLMJudge llmJudge(ObjectProvider<DecisionModel> decisionModels,
            ObjectProvider<ChatClient.Builder> chatBuilders, Environment environment) {
        String backend = environment.getProperty(LLMJudge.BACKEND_PROPERTY);
        boolean wantsDecision = LLMJudge.BACKEND_DECISION.equalsIgnoreCase(backend);
        boolean wantsChat = LLMJudge.BACKEND_CHAT.equalsIgnoreCase(backend);
        if (backend != null && !backend.isBlank() && !wantsDecision && !wantsChat) {
            throw new IllegalStateException("llmunit: unknown " + LLMJudge.BACKEND_PROPERTY + "='" + backend
                + "' (expected '" + LLMJudge.BACKEND_DECISION + "' or '" + LLMJudge.BACKEND_CHAT + "')");
        }

        if (wantsDecision) {
            DecisionModel decisionModel = uniqueDecisionModel(decisionModels);
            if (decisionModel == null) {
                throw new IllegalStateException("llmunit: " + LLMJudge.BACKEND_PROPERTY + "="
                    + LLMJudge.BACKEND_DECISION
                    + " but no DecisionModel bean is available (configure a Spring AI DecisionModel bean in your application, e.g. a System One starter)");
            }
            return LLMJudge.using(decisionModel);
        }
        if (wantsChat) {
            ChatClient.Builder chatBuilder = uniqueChatBuilder(chatBuilders);
            if (chatBuilder == null) {
                throw new IllegalStateException("llmunit: " + LLMJudge.BACKEND_PROPERTY + "="
                    + LLMJudge.BACKEND_CHAT + " but no ChatClient.Builder bean is available");
            }
            return LLMJudge.using(chatBuilder, environment.getProperty(LLMJudge.MODEL_PROPERTY));
        }

        DecisionModel decisionModel = uniqueDecisionModel(decisionModels);
        if (decisionModel != null) {
            return LLMJudge.using(decisionModel);
        }
        ChatClient.Builder chatBuilder = uniqueChatBuilder(chatBuilders);
        if (chatBuilder != null) {
            return LLMJudge.using(chatBuilder, environment.getProperty(LLMJudge.MODEL_PROPERTY));
        }
        throw new IllegalStateException(
            "llmunit: no DecisionModel or ChatClient.Builder bean is available; configure a decision model (preferred) or a chat model");
    }

    private static DecisionModel uniqueDecisionModel(ObjectProvider<DecisionModel> models) {
        long count = models.stream().count();
        if (count == 0) {
            return null;
        }
        DecisionModel unique = models.getIfUnique();
        if (unique == null) {
            throw new IllegalStateException(
                "llmunit: found multiple DecisionModel beans; define exactly one or mark one @Primary");
        }
        return unique;
    }

    private static ChatClient.Builder uniqueChatBuilder(ObjectProvider<ChatClient.Builder> builders) {
        long count = builders.stream().count();
        if (count == 0) {
            return null;
        }
        ChatClient.Builder unique = builders.getIfUnique();
        if (unique == null) {
            throw new IllegalStateException(
                "llmunit: found multiple ChatClient.Builder beans; define exactly one or mark one @Primary");
        }
        return unique;
    }

    static final class AnyJudgeBackendPresent extends AnyNestedCondition {

        AnyJudgeBackendPresent() {
            super(ConfigurationPhase.REGISTER_BEAN);
        }

        @ConditionalOnBean(DecisionModel.class)
        static class DecisionModelPresent {
        }

        @ConditionalOnBean(ChatClient.Builder.class)
        static class ChatClientBuilderPresent {
        }
    }
}
