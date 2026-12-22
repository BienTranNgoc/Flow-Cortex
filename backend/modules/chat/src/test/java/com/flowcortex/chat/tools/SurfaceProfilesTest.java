package com.flowcortex.chat.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class SurfaceProfilesTest {

    private static final ToolRegistry REGISTRY = new ToolRegistry(ChatToolsConfig.builtIn());
    private static final ChatSurface SURFACE = ChatSurface.MEMBER_CHAT;

    private static SurfaceProfile profile(String... tools) {
        return new SurfaceProfile(SURFACE, List.of(tools), 6);
    }

    @Test
    void aProfileNamingAnUnknownToolFailsNamingProfileAndTool() {
        assertThatThrownBy(() -> new SurfaceProfiles(REGISTRY, List.of(profile("find_workflows", "ghost"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("MEMBER_CHAT")
                .hasMessageContaining("'ghost'");
    }

    @Test
    void aToolNamedTwiceFails() {
        assertThatThrownBy(() -> new SurfaceProfiles(REGISTRY, List.of(profile("run_status", "run_status"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("twice");
    }

    @Test
    void twoProfilesForOneSurfaceFail() {
        assertThatThrownBy(() -> new SurfaceProfiles(REGISTRY, List.of(profile("run_status"), profile("run_status"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("two profiles");
    }

    @Test
    void aSurfaceWithoutAProfileFails() {
        assertThatThrownBy(() -> new SurfaceProfiles(REGISTRY, List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("no profile");
    }

    @Test
    void aToolTheModelMayNotCallCannotBeOffered() {
        ToolRegistry registry = new ToolRegistry(List.of(
                new ToolDescriptor("internal", "d", "{}", ToolRisk.READ, false, ToolPermission.SERVER_ONLY)));

        assertThatThrownBy(() -> new SurfaceProfiles(registry, List.of(profile("internal"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'internal'");
    }

    @Test
    void aProfileNeedsAtLeastOneRound() {
        assertThatThrownBy(() -> new SurfaceProfile(SURFACE, List.of(), 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void memberChatOffersTheThreeOriginalToolsFirstThenTheReadTools() {
        SurfaceProfiles profiles = new SurfaceProfiles(REGISTRY, ChatToolsConfig.builtInProfiles());

        assertThat(profiles.profile(SURFACE).tools()).containsExactly("find_workflows", "propose_run", "run_status",
                "list_my_runs", "get_workflow_inputs", "run_estimate");
        assertThat(profiles.profile(SURFACE).maxRounds()).isEqualTo(6);
        assertThat(profiles.declarations(SURFACE)).extracting("name")
                .containsExactly("find_workflows", "propose_run", "run_status", "list_my_runs",
                        "get_workflow_inputs", "run_estimate");
    }

    @Test
    void aServerOnlyToolIsRefusedByTheProfileNamingItAsServerOnly() {
        ToolRegistry registry = new ToolRegistry(List.of(
                new ToolDescriptor("internal", "d", "{}", ToolRisk.READ, false, ToolPermission.SERVER_ONLY)));

        assertThatThrownBy(() -> new SurfaceProfiles(registry, List.of(profile("internal"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("SERVER_ONLY");
    }
}
