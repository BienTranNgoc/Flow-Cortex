package com.flowcortex.app.devdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.content.api.ContentDocumentDefinition;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.user.api.TotpDevSeed;
import com.flowcortex.user.api.UserService;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.WorkflowService;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.api.WorkflowVisibility;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

class DevDataSeederTest {

    @Test
    void seedsUsersTotpAndWorkflowsOnFreshDatabase() throws Exception {
        UserService userService = mock(UserService.class);
        TotpDevSeed totpDevSeed = mock(TotpDevSeed.class);
        UUID admin1Id = UUID.randomUUID();
        when(userService.createInitialAdmin(anyString(), anyString(), anyString()))
                .thenReturn(userView(admin1Id, admin1Id));
        when(userService.createUser(eq(admin1Id), anyString(), anyString(), anyString(), eq("MEMBER")))
                .thenReturn(userView(UUID.randomUUID(), admin1Id));
        when(totpDevSeed.enrollWithSecret("admin1@flowcortex.dev", DevDataSeeder.ADMIN_1_TOTP_SECRET))
                .thenReturn(true);

        DevDataSeeder seeder = new DevDataSeeder();
        seeder.seedDemoUsers(userService, totpDevSeed).run(new DefaultApplicationArguments());

        verify(userService, times(3)).createInitialAdmin(anyString(), anyString(), anyString());
        verify(userService).createUser(eq(admin1Id), eq("member1@flowcortex.dev"), anyString(), anyString(),
                eq("MEMBER"));

        WorkflowService workflowService = mock(WorkflowService.class);
        when(workflowService.listVisibleWorkflows(any())).thenReturn(List.of());
        when(workflowService.createWorkflow(any(), anyString(), eq(true), any()))
                .thenAnswer(inv -> workflowView(inv.getArgument(1)));

        seeder.seedDemoWorkflows(workflowService).run(new DefaultApplicationArguments());

        verify(workflowService, times(5)).createWorkflow(any(), anyString(), eq(true), any());
    }

    @Test
    void skipsExistingUsersAndWorkflowsOnConflictOrAlreadySeeded() throws Exception {
        UserService userService = mock(UserService.class);
        TotpDevSeed totpDevSeed = mock(TotpDevSeed.class);
        when(userService.createInitialAdmin(anyString(), anyString(), anyString()))
                .thenThrow(new ConflictException(new LocalizedMessage("exists")));
        when(totpDevSeed.enrollWithSecret(anyString(), anyString())).thenReturn(false);

        DevDataSeeder seeder = new DevDataSeeder();
        seeder.seedDemoUsers(userService, totpDevSeed).run(new DefaultApplicationArguments());

        verify(userService, never()).createUser(any(), anyString(), anyString(), anyString(), anyString());

        UserService userService2 = mock(UserService.class);
        UUID admin1Id = UUID.randomUUID();
        when(userService2.createInitialAdmin(anyString(), anyString(), anyString()))
                .thenReturn(userView(admin1Id, admin1Id));
        when(userService2.createUser(eq(admin1Id), anyString(), anyString(), anyString(), eq("MEMBER")))
                .thenThrow(new ConflictException(new LocalizedMessage("member.exists")));

        seeder.seedDemoUsers(userService2, totpDevSeed).run(new DefaultApplicationArguments());

        WorkflowService workflowService = mock(WorkflowService.class);
        when(workflowService.listVisibleWorkflows(any())).thenReturn(List.of(
                workflowView("Echo Demo (all steps succeed)"),
                workflowView("Failing Demo (middle step errors)"),
                workflowView("Check a video file"),
                workflowView("Incomplete Demo (step 2 not configured)"),
                workflowView("CV Checker (Evaluate & Recommend Jobs)")));

        seeder.seedDemoWorkflows(workflowService).run(new DefaultApplicationArguments());

        verify(workflowService, never()).createWorkflow(any(), anyString(), anyBoolean(), any());
    }

    @Test
    void registersDevSampleContentDocument() {
        ContentDocumentDefinition def = new DevContentDocuments().devSampleDocument();

        assertThat(def.slug()).isEqualTo("dev-sample");
        assertThat(def.sectionTypes()).containsExactly("richText", "media");
        assertThat(def.publicHistory()).isTrue();
    }

    private static UserView userView(UUID id, UUID ownerId) {
        return new UserView(id, ownerId, "a@b.dev", "Name", "ADMIN", "Admin", "ACTIVE",
                Instant.now(), Instant.now(), "user", "ACTIVE", Instant.now(), null,
                List.of("PASSWORD"), false, false, false);
    }

    private static WorkflowView workflowView(String name) {
        return new WorkflowView(UUID.randomUUID(), UUID.randomUUID(), name, WorkflowVisibility.PUBLIC,
                Instant.now(), Instant.now(), List.of(), true, "published", UUID.randomUUID(), 1);
    }
}
