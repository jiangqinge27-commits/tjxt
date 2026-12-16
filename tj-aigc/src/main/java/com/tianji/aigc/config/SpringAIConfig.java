package com.tianji.aigc.config;

import com.tianji.aigc.advisor.RecordOptimizationAdvisor;
import com.tianji.aigc.memory.RedisChatMemory;
import io.micrometer.observation.ObservationRegistry;
import com.tianji.common.constants.Constant;
import com.tianji.common.utils.WebUtils;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.RetryCallback;
import org.springframework.retry.RetryContext;
import org.springframework.retry.RetryListener;
import org.springframework.retry.support.RetryTemplate;

@Configuration
public class SpringAIConfig {

    /**
     * 创建并配置自定义重试监听器Bean
     * <p>
     * 实现说明：
     * 1. 创建匿名RetryListener实现，在重试操作期间管理Web属性
     * 2. 将监听器注册到提供的RetryTemplate实例
     *
     * @param retryTemplate Spring Retry模板对象，用于注册重试监听器
     * @return RetryListener 已注册到模板的重试监听器实例，将由Spring容器管理
     */
    @Bean
    public RetryListener customizeRetryTemplate(RetryTemplate retryTemplate) {
        // 创建自定义重试监听器，实现以下核心功能：
        // - 重试开始时设置上下文标识
        // - 重试结束后清理上下文标识
        RetryListener retryListener = new RetryListener() {
            @Override
            public <T, E extends Throwable> boolean open(RetryContext context, RetryCallback<T, E> callback) {
                WebUtils.setAttribute(Constant.SPRING_AI_ATTR, Constant.SPRING_AI_FLAG);
                return true;
            }

            @Override
            public <T, E extends Throwable> void close(RetryContext context, RetryCallback<T, E> callback, Throwable throwable) {
                WebUtils.removeAttribute(Constant.SPRING_AI_ATTR);
            }
        };

        // 将监听器注册到重试模板
        retryTemplate.registerListener(retryListener);
        return retryListener;
    }

    /**
     * 手动创建 DeepSeek ChatModel，使其与 OpenAI 官方的 Embedding/Audio 连接互不干扰。
     * DeepSeek 使用 OpenAI 兼容的 Chat Completions 协议。
     */
    @Bean
    public OpenAiChatModel deepSeekChatModel(
            @Value("${tj.ai.deepseek.base-url:https://api.deepseek.com}") String baseUrl,
            @Value("${tj.ai.deepseek.api-key}") String apiKey,
            @Value("${tj.ai.deepseek.chat.options.model:deepseek-flash}") String model,
            @Value("${tj.ai.deepseek.chat.options.temperature:0.3}") double temperature,
            ToolCallingManager toolCallingManager,
            RetryTemplate retryTemplate,
            ObservationRegistry observationRegistry
    ) {
        OpenAiApi openAiApi = OpenAiApi.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .build();
        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(model)
                .temperature(temperature)
                .build();
        return OpenAiChatModel.builder()
                .openAiApi(openAiApi)
                .defaultOptions(options)
                .toolCallingManager(toolCallingManager)
                .retryTemplate(retryTemplate)
                .observationRegistry(observationRegistry)
                .build();
    }

    /**
     * 统一的 DeepSeek ChatClient，供路由智能体、业务智能体和通用文本接口使用。
     */
    @Bean
    public ChatClient deepSeekChatClient(OpenAiChatModel deepSeekChatModel,
                                        Advisor loggerAdvisor, // 日志记录器
                                        Advisor messageChatMemoryAdvisor, // 会话记忆
                                        Advisor recordOptimizationAdvisor
    ) {
        return ChatClient.builder(deepSeekChatModel)
                .defaultAdvisors(loggerAdvisor, messageChatMemoryAdvisor, recordOptimizationAdvisor)
                // 各业务 Agent 通过 tools() 按需注册课程查询、预下单等工具
                .build();
    }

    /**
     * 日志记录器
     */
    @Bean
    public Advisor loggerAdvisor() {
        return new SimpleLoggerAdvisor();
    }

    @Bean
    public ChatMemory redisChatMemory() {
        return new RedisChatMemory();
    }

    @Bean
    public Advisor messageChatMemoryAdvisor(ChatMemory redisChatMemory) {
        return new MessageChatMemoryAdvisor(redisChatMemory);
    }

    /**
     * 优化对话历史记录
     */
    @Bean
    public Advisor recordOptimizationAdvisor(RedisChatMemory redisChatMemory) {
        return new RecordOptimizationAdvisor(redisChatMemory);
    }
}
