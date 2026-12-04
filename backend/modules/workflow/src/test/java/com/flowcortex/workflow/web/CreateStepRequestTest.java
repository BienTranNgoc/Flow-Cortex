package com.flowcortex.workflow.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

/** How {@code position} of {@code POST /api/v1/workflows/{id}/steps} is read from the body. */
class CreateStepRequestTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    private Integer position(String token) {
        return mapper.readValue("{\"type\":\"echo\",\"position\":" + token + "}", CreateStepRequest.class).position();
    }

    @Test
    void aWholeNumberIsReadAndAMissingOrNullPositionAppends() {
        assertThat(position("2")).isEqualTo(2);
        assertThat(position("null")).isNull();
        assertThat(mapper.readValue("{\"type\":\"echo\"}", CreateStepRequest.class).position()).isNull();
    }

    @Test
    void aFractionOrAStringIsAMismatchNamingPositionNotARoundedPlace() {
        for (String token : new String[] {"1.5", "\"2\"", "2.0", "true", "[2]", "2147483648"}) {
            assertThatThrownBy(() -> position(token)).as(token)
                    .isInstanceOfSatisfying(MismatchedInputException.class, e ->
                            assertThat(e.getPath().get(0).getPropertyName()).isEqualTo("position"));
        }
    }
}
