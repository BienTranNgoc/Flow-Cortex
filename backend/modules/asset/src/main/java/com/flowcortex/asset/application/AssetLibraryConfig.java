package com.flowcortex.asset.application;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AssetLibraryProperties.class)
class AssetLibraryConfig {
}
