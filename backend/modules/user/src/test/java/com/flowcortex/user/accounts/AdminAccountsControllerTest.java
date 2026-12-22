package com.flowcortex.user.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.PageView;
import com.flowcortex.user.accounts.AdminAccountsController.ChangeRoleRequest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class AdminAccountsControllerTest {

    private AdminAccountService service;
    private AdminAccountsController controller;

    @BeforeEach
    void setUp() {
        service = mock(AdminAccountService.class);
        controller = new AdminAccountsController(service);
    }

    @Test
    void listChangeRoleDeactivateAndActivateDelegateToService() {
        UUID callerId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(callerId.toString()).build();
        AdminAccountResponse item = new AdminAccountResponse(targetId, "a@b.com", "Alice", "SUPPORT", "Support",
                "ACTIVE", false, null, Instant.now());
        PageView<AdminAccountResponse> page = new PageView<>(List.of(item), 0, 20, 1);

        when(service.list("SUPPORT", "ali", 0, 20)).thenReturn(page);
        assertThat(controller.list("SUPPORT", "ali", 0, 20)).isEqualTo(ResponseEntity.ok(page));

        when(service.changeRole(callerId, targetId, "SUPPORT")).thenReturn(item);
        assertThat(controller.changeRole(jwt, targetId, new ChangeRoleRequest("SUPPORT")))
                .isEqualTo(ResponseEntity.ok(item));

        when(service.deactivate(callerId, targetId)).thenReturn(item);
        assertThat(controller.deactivate(jwt, targetId)).isEqualTo(ResponseEntity.ok(item));

        when(service.activate(targetId)).thenReturn(item);
        assertThat(controller.activate(targetId)).isEqualTo(ResponseEntity.ok(item));
    }
}
