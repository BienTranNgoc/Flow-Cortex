package com.flowcortex.workflow.application;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Binds {@link ImageGenProperties}; without it the record is declared but never bound. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ImageGenProperties.class)
class ImageGenPropertiesConfig {
}
