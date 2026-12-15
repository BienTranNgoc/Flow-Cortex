package com.flowcortex.chat.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.chat.tools.ParamValidator.Problem;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ParamValidatorTest {

    private static final ParamValidator PROPOSE = ParamValidator.compile("propose_run",
            ChatToolsConfig.PROPOSE_SCHEMA);

    @Test
    void validArgumentsHaveNoProblems() {
        assertThat(PROPOSE.validate("{\"workflowId\":\"" + UUID.randomUUID() + "\",\"inputText\":\"hi\"}")).isEmpty();
        assertThat(PROPOSE.validate("{\"workflowId\":\"w\",\"extra\":1}")).isEmpty();
    }

    @Test
    void aMissingRequiredFieldIsAProblemAtThatField() {
        List<Problem> problems = PROPOSE.validate("{}");

        assertThat(problems).hasSize(1);
        assertThat(problems.get(0).path()).isEqualTo("$.workflowId");
        assertThat(problems.get(0).message()).isNotBlank();
    }

    @Test
    void aWrongTypeIsAProblemAtThePathOfTheValueAcrossNestedObjects() {
        List<Problem> problems = PROPOSE.validate("{\"workflowId\":5,\"productVideo\":{\"productName\":[]}}");

        assertThat(problems).extracting(Problem::path)
                .containsExactlyInAnyOrder("$.workflowId", "$.productVideo.productName");
    }

    @Test
    void blankArgumentsCountAsAnEmptyObjectAndNonObjectArgumentsAreRefused() {
        assertThat(PROPOSE.validate("")).extracting(Problem::path).containsExactly("$.workflowId");
        assertThat(PROPOSE.validate(null)).extracting(Problem::path).containsExactly("$.workflowId");
        assertThat(PROPOSE.validate("[1]")).extracting(Problem::path).containsExactly("$");
    }

    @Test
    void argumentsThatAreNotJsonAreOneProblem() {
        assertThat(PROPOSE.validate("{not json")).containsExactly(
                new Problem("$", "The arguments are not valid JSON."));
    }

    @Test
    void atMostTenProblemsAreReportedAndEachMessageIsShort() {
        StringBuilder schema = new StringBuilder("{\"type\":\"OBJECT\",\"properties\":{");
        StringBuilder args = new StringBuilder("{");
        for (int i = 0; i < 15; i++) {
            schema.append(i == 0 ? "" : ",").append("\"f").append(i).append("\":{\"type\":\"STRING\"}");
            args.append(i == 0 ? "" : ",").append("\"f").append(i).append("\":").append(i);
        }
        ParamValidator many = ParamValidator.compile("many", schema.append("}}").toString());

        assertThat(many.validate(args.append("}").toString())).hasSize(ParamValidator.MAX_PROBLEMS)
                .allSatisfy(problem -> assertThat(problem.message().length())
                        .isLessThanOrEqualTo(ParamValidator.MAX_MESSAGE_CHARS));
    }

    @Test
    void theProvidersCapitalTypeNamesAreUnderstoodAndEnumsAreChecked() {
        ParamValidator runs = ParamValidator.compile("list_my_runs", ChatToolsConfig.MY_RUNS_SCHEMA);

        assertThat(runs.validate("{}")).isEmpty();
        assertThat(runs.validate("{\"status\":\"completed\"}")).isEmpty();
        assertThat(runs.validate("{\"status\":\"sleeping\"}")).extracting(Problem::path)
                .containsExactly("$.status");
    }

    @Test
    void anEmptySchemaAcceptsAnyArguments() {
        assertThat(ParamValidator.compile("any", "{}").validate("{\"a\":1}")).isEmpty();
    }

    @Test
    void aSchemaThatIsNotUsableFailsNamingTheTool() {
        assertThatThrownBy(() -> ParamValidator.compile("broken", "{nope"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'broken'");
        assertThatThrownBy(() -> ParamValidator.compile("broken", "\"text\""))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'broken'");
    }
}
