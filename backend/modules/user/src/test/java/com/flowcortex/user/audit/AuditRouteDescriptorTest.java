package com.flowcortex.user.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.audit.AdminAudit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

class AuditRouteDescriptorTest {

    static class SamplePayload {}

    static class SampleController {
        @AdminAudit("item.create")
        public void create(@RequestBody SamplePayload body) {}

        public void bulkArray(@RequestBody SamplePayload[] body) {}

        public void bulkList(@RequestBody List<SamplePayload> body) {}

        public void mapBody(@RequestBody Map<String, String> body) {}

        public <T> void genericBody(@RequestBody T body) {}
    }

    @Test
    void extractsMethodsPatternsPathVariablesAnnotationsAndBodyTypes() throws NoSuchMethodException {
        RequestMappingHandlerMapping mapping = mock(RequestMappingHandlerMapping.class);
        SampleController controller = new SampleController();
        when(mapping.getHandlerMethods()).thenReturn(Map.of(
                RequestMappingInfo.paths("/a/{id:[0-9]+}").methods(RequestMethod.POST).build(),
                new HandlerMethod(controller, SampleController.class.getMethod("create", SamplePayload.class)),
                RequestMappingInfo.paths("/b").build(),
                new HandlerMethod(controller, SampleController.class.getMethod("bulkArray", SamplePayload[].class)),
                RequestMappingInfo.paths("/c").methods(RequestMethod.PUT).build(),
                new HandlerMethod(controller, SampleController.class.getMethod("bulkList", List.class)),
                RequestMappingInfo.paths("/d").methods(RequestMethod.PATCH).build(),
                new HandlerMethod(controller, SampleController.class.getMethod("mapBody", Map.class)),
                RequestMappingInfo.paths("/e").methods(RequestMethod.DELETE).build(),
                new HandlerMethod(controller, SampleController.class.getMethod("genericBody", Object.class))));

        List<AuditRouteDescriptor> descriptors = AuditRouteDescriptor.from(mapping);

        assertThat(descriptors).hasSize(5);
        assertThat(descriptors.get(0).method()).isEqualTo("POST");
        assertThat(descriptors.get(0).pathVariables()).containsExactly("id");
        assertThat(descriptors.get(0).audit().value()).isEqualTo("item.create");
        assertThat(descriptors.get(0).bodyType()).isEqualTo(SamplePayload.class);

        assertThat(descriptors.get(1).method()).isEqualTo("ANY");
        assertThat(descriptors.get(1).bodyType()).isEqualTo(SamplePayload.class);

        assertThat(descriptors.get(2).bodyType()).isEqualTo(SamplePayload.class);
        assertThat(descriptors.get(3).bodyType()).isEqualTo(Map.class);
        assertThat(descriptors.get(4).bodyType()).isEqualTo(Object.class);
    }
}
