package com.flowcortex.chat.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;
import org.junit.jupiter.api.Test;

class ToolRegistryTest {

    private static ToolDescriptor tool(String name, ToolRisk risk, boolean needsApproval, boolean modelCallable) {
        return new ToolDescriptor(name, "d", "{}", risk, needsApproval,
                modelCallable ? ToolPermission.MODEL : ToolPermission.SERVER_ONLY);
    }

    @Test
    void aForbiddenNameCannotBeRegisteredAndTheFailureNamesIt() {
        for (String name : List.of("start_run", "run_workflow", "run_start", "execute_run", "run_confirm")) {
            assertThatThrownBy(() -> new ToolRegistry(List.of(tool(name, ToolRisk.READ, false, true))))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'" + name + "'");
        }
        assertThatThrownBy(() -> new ToolRegistry(List.of(tool(" Run_Workflow ", ToolRisk.READ, false, true))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("forbidden");
        assertThat(ToolRegistry.isForbidden("start_run")).isTrue();
        assertThat(ToolRegistry.isForbidden("run_status")).isFalse();
        assertThat(ToolRegistry.isForbidden(null)).isFalse();
    }

    @Test
    void aSchemaThatCannotBeCompiledStopsTheRegistry() {
        assertThatThrownBy(() -> new ToolRegistry(List.of(new ToolDescriptor("bad", "d", "{not json", ToolRisk.READ,
                false, ToolPermission.MODEL)))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'bad'");
        assertThatThrownBy(() -> new ToolRegistry(List.of(new ToolDescriptor("bad", "d", "[]", ToolRisk.READ,
                false, ToolPermission.MODEL)))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'bad'");
        assertThatThrownBy(() -> new ToolRegistry(List.of(new ToolDescriptor("bad", "d",
                "{\"type\":\"OBJECT\",\"properties\":{\"a\":{\"type\":\"STRING\",\"minLength\":\"x\"}}}",
                ToolRisk.READ, false, ToolPermission.MODEL)))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'bad'");
    }

    @Test
    void aDuplicateNameFailsAndNamesTheTool() {
        assertThatThrownBy(() -> new ToolRegistry(List.of(tool("a", ToolRisk.READ, false, true),
                tool("a", ToolRisk.WRITE, false, true))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'a'");
    }

    @Test
    void aMissingRiskClassFailsAndNamesTheTool() {
        assertThatThrownBy(() -> tool("no_risk", null, false, true))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("no_risk");
    }

    @Test
    void aSpendToolTheModelMayCallNeedsApproval() {
        assertThatThrownBy(() -> tool("pay", ToolRisk.SPEND, false, true))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("pay");
        assertThat(tool("pay", ToolRisk.SPEND, true, true).needsApproval()).isTrue();
        assertThat(tool("pay", ToolRisk.SPEND, false, false).modelCallable()).isFalse();
    }

    @Test
    void theBuiltInToolsAreRegisteredClassifiedAndFoundByName() {
        ToolRegistry registry = new ToolRegistry(ChatToolsConfig.builtIn());

        assertThat(registry.all()).extracting(ToolDescriptor::name)
                .containsExactly("find_workflows", "propose_run", "run_status", "list_my_runs",
                        "get_workflow_inputs", "run_estimate");
        assertThat(registry.find("propose_run")).get().extracting(ToolDescriptor::risk).isEqualTo(ToolRisk.WRITE);
        assertThat(registry.find("propose_run")).get().extracting(ToolDescriptor::needsApproval).isEqualTo(true);
        assertThat(registry.find("start_run")).isEmpty();
        assertThat(registry.find(null)).isEmpty();
        assertThat(registry.all()).noneMatch(tool -> tool.risk() == ToolRisk.SPEND);
        assertThat(registry.all()).allMatch(ToolDescriptor::modelCallable);
        assertThat(registry.all()).extracting(ToolDescriptor::name, ToolDescriptor::risk)
                .containsExactly(tuple("find_workflows", ToolRisk.READ), tuple("propose_run", ToolRisk.WRITE),
                        tuple("run_status", ToolRisk.READ), tuple("list_my_runs", ToolRisk.READ),
                        tuple("get_workflow_inputs", ToolRisk.READ), tuple("run_estimate", ToolRisk.READ));
    }
}
