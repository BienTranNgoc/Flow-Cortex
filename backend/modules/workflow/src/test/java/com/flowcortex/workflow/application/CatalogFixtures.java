package com.flowcortex.workflow.application;

import com.flowcortex.llm.api.CapabilityState;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import java.nio.charset.StandardCharsets;
import org.springframework.context.MessageSource;
import org.springframework.context.support.ResourceBundleMessageSource;

/** What a test that builds a {@link WorkflowWriteAccess} passes for the catalog and the shared message bundle. */
final class CatalogFixtures {

    /** A catalog whose snapshot has not loaded: it switches nothing off and resolves nothing. */
    static final ModelCatalog UNPRIMED = new ModelCatalog() {
        @Override
        public ModelResolution resolve(String capability, String pin) {
            return new ModelResolution.Refused(ModelResolution.Code.CATALOG_UNAVAILABLE, capability, java.util.List.of());
        }

        @Override
        public CapabilityState capabilityState(String capability) {
            return CapabilityState.UNPRIMED;
        }
    };

    /** The application's own bundle, {@code i18n/messages} and {@code i18n/messages_vi}. */
    static MessageSource messages() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("i18n/messages");
        source.setDefaultEncoding(StandardCharsets.UTF_8.name());
        source.setFallbackToSystemLocale(false);
        return source;
    }

    private CatalogFixtures() {}
}
