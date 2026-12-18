package com.flowcortex.user.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.PageView;
import com.flowcortex.user.api.UserQuery;
import com.flowcortex.user.api.UserQuery.Sort;
import com.flowcortex.user.api.UserService;
import com.flowcortex.user.api.UserStats;
import com.flowcortex.user.api.UserView;
import com.flowcortex.user.domain.AccountState;
import com.flowcortex.user.web.UsersController.CreateUserRequest;
import com.flowcortex.user.web.UsersController.UpdateUserRequest;
import com.flowcortex.user.web.UsersController.UserResponse;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class UsersControllerTest {

    private static final Instant NOW = Instant.parse("2026-10-14T12:00:00Z");

    private UserService userService;
    private UsersController controller;
    private UUID callerId;
    private Jwt jwt;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        controller = new UsersController(userService);
        callerId = UUID.randomUUID();
        jwt = Jwt.withTokenValue("t").header("alg", "none").subject(callerId.toString()).build();
    }

    private UserView sampleView(UUID id) {
        return new UserView(id, callerId, "alice@example.com", "Alice Smith", "MEMBER", "Member",
                "ACTIVE", NOW, NOW, "alice", "active", NOW, null, List.of("password"), false, false, false);
    }

    @Test
    void listStatsCreateGetUpdateDeleteAndResetTotp() {
        UUID id = UUID.randomUUID();
        UserView view = sampleView(id);
        UserQuery query = new UserQuery("ali", Optional.of("MEMBER"), Optional.of(AccountState.ACTIVE), Sort.NAME);
        when(userService.searchUsers(callerId, query, 0, 20)).thenReturn(new PageView<>(List.of(view), 0, 20, 1));

        ResponseEntity<PageView<UserResponse>> listed = controller.list(jwt, 0, 20, "ali", "MEMBER", "active", "name");
        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listed.getBody().items()).singleElement().satisfies(u -> {
            assertThat(u.email()).isNotEqualTo("alice@example.com");
            assertThat(u.name()).isNotEqualTo("Alice Smith");
        });

        UserStats stats = new UserStats(5, 3, 1, 0, 1, 2);
        when(userService.userStats(callerId)).thenReturn(stats);
        assertThat(controller.stats(jwt)).isEqualTo(ResponseEntity.ok(stats));

        when(userService.createUser(callerId, "alice@example.com", "Pass1234!", "Alice Smith", "MEMBER"))
                .thenReturn(view);
        ResponseEntity<UserResponse> created = controller.create(jwt,
                new CreateUserRequest("alice@example.com", "Pass1234!", "Alice Smith", "MEMBER"));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        when(userService.getUser(callerId, id)).thenReturn(view);
        assertThat(controller.get(jwt, id).getStatusCode()).isEqualTo(HttpStatus.OK);

        when(userService.updateUser(callerId, id, "a2@example.com", "Alice", "MEMBER", "ACTIVE")).thenReturn(view);
        assertThat(controller.update(jwt, id, new UpdateUserRequest("a2@example.com", "Alice", "MEMBER", "ACTIVE"))
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(controller.delete(jwt, id).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(userService).deleteUser(callerId, id);

        assertThat(controller.resetTotp(jwt, id).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(userService).resetTotp(callerId, id);
    }
}
