package com.flowcortex.chat.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ChatProperties.class, ChatHistoryProperties.class, ChatMemoryProperties.class,
        ChatLogProperties.class})
class ChatConfig {
}
