package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import static org.assertj.core.api.Assertions.*;

/** Phase 5: checkinn.agent.conversation-store selects the store; default IN_MEMORY; any other value stops startup. */
class ConversationStoreSelectionTest {
    @Configuration(proxyBeanMethods = false) @EnableConfigurationProperties(AgentProperties.class) static class Props {}
    final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Props.class);

    @Test void defaultIsInMemory() {
        runner.run(context -> assertThat(context.getBean(AgentProperties.class).conversationStoreType()).isEqualTo(AgentProperties.ConversationStoreType.IN_MEMORY));
        assertThat(OrchestrationConfiguration.conversationStore(AgentProperties.ConversationStoreType.IN_MEMORY, Clock.systemUTC(),
                () -> { throw new AssertionError("IN_MEMORY must not touch Redis"); })).isInstanceOf(InMemoryConversationStore.class);
        assertThat(OrchestrationTest.limits().conversationStoreType()).isEqualTo(AgentProperties.ConversationStoreType.IN_MEMORY);
        assertThat(OrchestrationTest.limits().withNlu(AgentProperties.Nlu.HYBRID).conversationStoreType()).isEqualTo(AgentProperties.ConversationStoreType.IN_MEMORY);
    }

    @Test void redisBuildsTheRedisStoreOnBootsTemplate() {
        runner.withPropertyValues("checkinn.agent.conversation-store=REDIS")
                .run(context -> assertThat(context.getBean(AgentProperties.class).conversationStoreType()).isEqualTo(AgentProperties.ConversationStoreType.REDIS));
        var factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", 1)); // never connected here
        factory.afterPropertiesSet();
        try {
            var template = new StringRedisTemplate(factory); template.afterPropertiesSet();
            assertThat(OrchestrationConfiguration.conversationStore(AgentProperties.ConversationStoreType.REDIS, Clock.systemUTC(), () -> template))
                    .isInstanceOf(RedisConversationStore.class);
        } finally { factory.destroy(); }
    }

    @Test void anyOtherValueStopsStartup() {
        for (String value : new String[] {"redis", "In_Memory", "IN-MEMORY", "MEMORY", "REDIS_CLUSTER", " "})
            runner.withPropertyValues("checkinn.agent.conversation-store=" + value)
                    .run(context -> assertThat(context).as(value).hasFailed());
    }
}
