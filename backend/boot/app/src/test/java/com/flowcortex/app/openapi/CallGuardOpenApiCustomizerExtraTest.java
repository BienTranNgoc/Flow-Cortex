package com.flowcortex.app.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import org.junit.jupiter.api.Test;

class CallGuardOpenApiCustomizerExtraTest {

    @Test
    void handlesNullPathsAndNullResponsesAndExistingHeadersAndRefParams() {
        CallGuardOpenApiCustomizer customizer = new CallGuardOpenApiCustomizer();

        OpenAPI empty = new OpenAPI();
        customizer.customise(empty);
        assertThat(empty.getPaths()).isNull();

        Operation opNullResponses = new Operation()
                .addParametersItem(new Parameter().$ref("#/components/parameters/" + CallGuardOpenApiCustomizer.IDEMPOTENCY_KEY));
        Operation opWithRefAndHeaders = new Operation()
                .addParametersItem(new Parameter().name("Other-Header"))
                .addParametersItem(new Parameter().$ref("#/components/parameters/OtherRef"))
                .responses(new ApiResponses()
                        .addApiResponse("200", new ApiResponse().$ref("#/components/responses/Ok"))
                        .addApiResponse("201", new ApiResponse().addHeaderObject("Idempotent-Replayed", new Header()))
                        .addApiResponse("202", new ApiResponse().addHeaderObject("X-Other", new Header()))
                        .addApiResponse("400", new ApiResponse().description("existing")));

        Paths paths = new Paths();
        paths.addPathItem("/api/v1/workflows", new PathItem().post(opNullResponses));
        paths.addPathItem("/api/v1/workflows/{id}/runs", new PathItem().post(opWithRefAndHeaders));

        OpenAPI api = new OpenAPI().paths(paths);
        customizer.customise(api);

        assertThat(opNullResponses.getParameters()).hasSize(1);
        assertThat(opNullResponses.getResponses()).containsKeys("400", "409", "422", "429");
        assertThat(opWithRefAndHeaders.getParameters()).hasSize(3);
        assertThat(opWithRefAndHeaders.getResponses().get("202").getHeaders()).containsKey("Idempotent-Replayed");
    }
}
