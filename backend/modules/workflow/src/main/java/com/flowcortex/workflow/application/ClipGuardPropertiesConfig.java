package com.flowcortex.workflow.application;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ClipGuardProperties.class)
class ClipGuardPropertiesConfig {
}
