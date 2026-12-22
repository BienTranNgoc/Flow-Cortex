package com.flowcortex.llm.image;

import com.flowcortex.llm.api.image.ImageGeneration;
import com.flowcortex.llm.api.image.ImageModelAdapter;
import com.flowcortex.llm.gemini.GeminiProperties;
import com.flowcortex.llm.image.fal.FalImageAdapter;
import com.flowcortex.llm.image.fal.FalRegisteredProvider;
import com.flowcortex.llm.image.gemini.GeminiImageAdapter;
import com.flowcortex.llm.image.gemini.GeminiImageRegisteredProvider;
import com.flowcortex.llm.image.ideogram.IdeogramAdapter;
import com.flowcortex.llm.image.ideogram.IdeogramRegisteredProvider;
import com.flowcortex.llm.image.selfhost.SelfhostImageAdapter;
import com.flowcortex.llm.image.selfhost.SelfhostImageRegisteredProvider;
import com.flowcortex.llm.registry.RegisteredProvider;
import com.flowcortex.llm.vendor.VendorHttp;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ImageProperties.class)
class ImageProvidersConfig {

    @Bean
    VendorHttp imageVendorHttp() {
        return new VendorHttp();
    }

    @Bean
    FalRegisteredProvider falRegisteredProvider(ImageProperties properties) {
        return new FalRegisteredProvider(properties.falApiKey());
    }

    @Bean
    FalImageAdapter falImageAdapter(ImageProperties properties, VendorHttp imageVendorHttp) {
        return new FalImageAdapter(imageVendorHttp, properties.falApiKey(), properties.deadline());
    }

    @Bean
    GeminiImageRegisteredProvider geminiImageRegisteredProvider(GeminiProperties gemini) {
        return new GeminiImageRegisteredProvider(gemini);
    }

    @Bean
    GeminiImageAdapter geminiImageAdapter(GeminiProperties gemini, ImageProperties properties,
            VendorHttp imageVendorHttp) {
        return new GeminiImageAdapter(gemini, properties.deadline(), imageVendorHttp, Thread::sleep);
    }

    @Bean
    IdeogramRegisteredProvider ideogramRegisteredProvider(ImageProperties properties) {
        return new IdeogramRegisteredProvider(properties.ideogramApiKey());
    }

    @Bean
    IdeogramAdapter ideogramAdapter(ImageProperties properties, VendorHttp imageVendorHttp) {
        return new IdeogramAdapter(properties.ideogramApiKey(), imageVendorHttp, properties.deadline());
    }

    @Bean
    SelfhostImageRegisteredProvider selfhostImageRegisteredProvider(ImageProperties properties) {
        return new SelfhostImageRegisteredProvider(properties.selfhostImageBaseUrl());
    }

    @Bean
    SelfhostImageAdapter selfhostImageAdapter(ImageProperties properties) {
        return new SelfhostImageAdapter(properties.selfhostImageBaseUrl(), properties.selfhostImageTimeout());
    }

    @Bean
    ImageGeneration imageGeneration(List<ImageModelAdapter> adapters, List<RegisteredProvider> providers,
            ImageProperties properties) {
        return new ImageGenerationService(adapters, providers, properties.deadline());
    }
}
