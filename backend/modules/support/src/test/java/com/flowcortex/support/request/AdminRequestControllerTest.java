package com.flowcortex.support.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.support.request.AdminRequestController.AdminReplyRequest;
import com.flowcortex.support.request.AdminRequestController.AssigneeRequest;
import com.flowcortex.support.request.AdminRequestController.BulkAssignRequest;
import com.flowcortex.support.request.AdminRequestController.StatusRequest;
import com.flowcortex.support.request.RequestViews.AdminDetail;
import com.flowcortex.support.request.RequestViews.AdminFacets;
import com.flowcortex.support.request.RequestViews.AdminPage;
import com.flowcortex.support.request.RequestViews.AssigneeCount;
import com.flowcortex.support.request.RequestViews.AssigneeFacet;
import com.flowcortex.support.request.RequestViews.BulkAssignResult;
import com.flowcortex.support.request.RequestViews.Count;
import com.flowcortex.support.request.RequestViews.Requester;
import com.flowcortex.support.request.RequestViews.SlaSummary;
import com.flowcortex.support.web.SupportCaller;
import com.flowcortex.user.api.AdminPermissions;
import com.flowcortex.user.api.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class AdminRequestControllerTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");

    private final RequestService requests = mock(RequestService.class);
    private final SupportCaller caller = mock(SupportCaller.class);
    private final AdminPermissions permissions = mock(AdminPermissions.class);
    private final AdminRequestController controller = new AdminRequestController(requests, caller, permissions);
    private final Jwt jwt = mock(Jwt.class);
    private final UUID adminId = UUID.randomUUID();
    private final AdminDetail detail = new AdminDetail(1L, "credit", "Sub", "in_progress", null, false, NOW, NOW,
            null, new Requester(UUID.randomUUID(), "u@example.com", false), null, List.of(), null, false, List.of());

    @BeforeEach
    void setUp() {
        when(caller.require(jwt)).thenReturn(
                new CurrentUser(adminId, adminId, "a@example.com", "A", "ADMIN", "ACTIVE", true, false));
    }

    @Test
    void readEndpointsDelegateToService() {
        AdminPage page = new AdminPage(List.of(), 0, 20, 0);
        SlaSummary sla = new SlaSummary(2L, 3L);
        AdminFacets facets = new AdminFacets(List.of(), List.of(), List.of(),
                new AssigneeFacet(1L, 2L, List.of(new AssigneeCount(adminId, "a@example.com", 2L))));

        when(requests.page("new", "credit", "me", "today", "42", "at_risk", "oldest", 1, adminId)).thenReturn(page);
        when(requests.slaSummary("new", "credit", "me", "today", "42", adminId)).thenReturn(sla);
        when(requests.facets("new", "credit", "me", "today", "42", adminId)).thenReturn(facets);
        when(requests.openCount()).thenReturn(9L);
        when(requests.adminDetail(1L)).thenReturn(detail);

        assertThat(controller.list(jwt, "new", "credit", "me", "today", "42", "at_risk", "oldest", 1)).isSameAs(page);
        assertThat(controller.slaSummary(jwt, "new", "credit", "me", "today", "42")).isSameAs(sla);
        assertThat(controller.facets(jwt, "new", "credit", "me", "today", "42")).isSameAs(facets);
        assertThat(controller.openCount()).isEqualTo(new Count(9L));
        assertThat(controller.detail(1L)).isSameAs(detail);
    }

    @Test
    void replyChecksClosePermissionOnlyWhenResolving() {
        when(requests.adminReply(adminId, 1L, "reply", List.of(), "waiting_member", Optional.empty()))
                .thenReturn(detail);
        when(requests.adminReply(adminId, 1L, "done", List.of(), "resolved", Optional.empty())).thenReturn(detail);

        ResponseEntity<AdminDetail> waiting = controller.reply(jwt, 1L, null,
                new AdminReplyRequest("reply", List.of(), "waiting_member"));
        assertThat(waiting.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        verify(permissions, never()).require(adminId, Permission.SUPPORT_TICKET_CLOSE);

        ResponseEntity<AdminDetail> resolved = controller.reply(jwt, 1L, null,
                new AdminReplyRequest("done", List.of(), "resolved"));
        assertThat(resolved.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        verify(permissions).require(adminId, Permission.SUPPORT_TICKET_CLOSE);
    }

    @Test
    void statusAssignAndBulkAssignDelegateToService() {
        UUID assignee = UUID.randomUUID();
        BulkAssignResult bulkResult = new BulkAssignResult(List.of(1L, 2L), List.of(), List.of());

        when(requests.setStatus(1L, "closed")).thenReturn(detail);
        when(requests.assign(adminId, 1L, assignee)).thenReturn(detail);
        when(requests.bulkAssign(adminId, List.of(1L, 2L), assignee)).thenReturn(bulkResult);

        assertThat(controller.status(1L, new StatusRequest("closed"))).isSameAs(detail);
        assertThat(controller.assign(jwt, 1L, new AssigneeRequest(assignee))).isSameAs(detail);
        assertThat(controller.bulkAssign(jwt, new BulkAssignRequest(List.of(1L, 2L), assignee)))
                .isSameAs(bulkResult);
    }
}
