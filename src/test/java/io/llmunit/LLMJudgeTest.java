package io.llmunit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.llmunit.eval.LLMJudge;
import io.llmunit.eval.LLMUnitJudgeAutoConfiguration;
import io.llmunit.support.StubDecisionModel;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.decision.DecisionModel;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class LLMJudgeTest {

    @Test
    void usesApplicationModelWhenNoOverrideIsConfigured() {
        CapturingChatModel model = new CapturingChatModel();
        ChatClient client = LLMJudge.using(ChatClient.builder(model)).builder().build();

        client.prompt().user("q").call().content();

        assertNull(model.seenModel);
    }

    @Test
    void overridesModelWhenConfigured() {
        CapturingChatModel model = new CapturingChatModel();
        ChatClient client = LLMJudge.using(ChatClient.builder(model), "judge-model").builder().build();

        client.prompt().user("q").call().content();

        assertEquals("judge-model", model.seenModel);
    }

    @Test
    void blankOverrideFallsBackToApplicationModel() {
        CapturingChatModel model = new CapturingChatModel();
        ChatClient client = LLMJudge.using(ChatClient.builder(model), "  ").builder().build();

        client.prompt().user("q").call().content();

        assertNull(model.seenModel);
    }

    @Test
    void autoConfigurationReadsOptionalProperty() {
        CapturingChatModel model = new CapturingChatModel();
        ChatClient.Builder appBuilder = ChatClient.builder(model);
        DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
        beanFactory.registerSingleton("appBuilder", appBuilder);

        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(
            new MapPropertySource("test", Map.of(LLMJudge.MODEL_PROPERTY, "judge-from-property")));

        LLMJudge judge = new LLMUnitJudgeAutoConfiguration()
            .llmJudge(beanFactory.getBeanProvider(org.springframework.ai.decision.DecisionModel.class),
                beanFactory.getBeanProvider(ChatClient.Builder.class), environment);
        judge.builder().build().prompt().user("q").call().content();

        assertEquals("judge-from-property", model.seenModel);
    }

    @Test
    void autoConfigurationFallsBackToApplicationModel() {
        CapturingChatModel model = new CapturingChatModel();
        ChatClient.Builder appBuilder = ChatClient.builder(model);
        DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
        beanFactory.registerSingleton("appBuilder", appBuilder);

        LLMJudge judge = new LLMUnitJudgeAutoConfiguration()
            .llmJudge(beanFactory.getBeanProvider(DecisionModel.class),
                beanFactory.getBeanProvider(ChatClient.Builder.class), new StandardEnvironment());
        judge.builder().build().prompt().user("q").call().content();

        assertNull(model.seenModel);
    }

    @Test
    void autoConfigurationPrefersDecisionModelWhenAvailable() {
        DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
        beanFactory.registerSingleton("decisionModel", new StubDecisionModel(0.9));
        beanFactory.registerSingleton("appBuilder", ChatClient.builder(new CapturingChatModel()));

        LLMJudge judge = new LLMUnitJudgeAutoConfiguration()
            .llmJudge(beanFactory.getBeanProvider(DecisionModel.class),
                beanFactory.getBeanProvider(ChatClient.Builder.class), new StandardEnvironment());

        assertTrue(judge.isDecision());
    }

    @Test
    void autoConfigurationCanForceChatBackend() {
        CapturingChatModel model = new CapturingChatModel();
        DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
        beanFactory.registerSingleton("decisionModel", new StubDecisionModel(0.9));
        beanFactory.registerSingleton("appBuilder", ChatClient.builder(model));

        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(
            new MapPropertySource("test", Map.of(LLMJudge.BACKEND_PROPERTY, LLMJudge.BACKEND_CHAT)));

        LLMJudge judge = new LLMUnitJudgeAutoConfiguration()
            .llmJudge(beanFactory.getBeanProvider(DecisionModel.class),
                beanFactory.getBeanProvider(ChatClient.Builder.class), environment);
        judge.builder().build().prompt().user("q").call().content();

        assertTrue(!judge.isDecision());
        assertNull(model.seenModel);
    }

    @Test
    void autoConfigurationFailsWhenNoBackendAvailable() {
        DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new LLMUnitJudgeAutoConfiguration()
            .llmJudge(beanFactory.getBeanProvider(DecisionModel.class),
                beanFactory.getBeanProvider(ChatClient.Builder.class), new StandardEnvironment()));
        assertTrue(e.getMessage().contains("no DecisionModel or ChatClient.Builder"));
    }

    private static final class CapturingChatModel implements ChatModel {

        private String seenModel;

        @Override
        public ChatResponse call(Prompt prompt) {
            seenModel = prompt.getOptions() == null ? null : prompt.getOptions().getModel();
            return new ChatResponse(List.of(
                new Generation(AssistantMessage.builder().content("ok").build())));
        }
    }
}
