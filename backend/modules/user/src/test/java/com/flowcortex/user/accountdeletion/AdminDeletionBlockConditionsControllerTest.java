package com.flowcortex.user.accountdeletion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.accountdeletion.AdminDeletionBlockConditionsController.ConditionUpdate;
import com.flowcortex.user.accountdeletion.AdminDeletionBlockConditionsController.ConditionView;
import com.flowcortex.user.accountdeletion.DeletionBlockConditionStore.Condition;
import com.flowcortex.user.api.AccountDeletionBlocker;
import com.flowcortex.user.api.UserDirectory;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class AdminDeletionBlockConditionsControllerTest {

    private final DeletionBlockerRegistry registry = mock(DeletionBlockerRegistry.class);
    private final DeletionBlockConditionStore store = mock(DeletionBlockConditionStore.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final Instant now = Instant.parse("2026-03-01T10:00:00Z");
    private final AdminDeletionBlockConditionsController controller = new AdminDeletionBlockConditionsController(
            registry, store, users, Clock.fixed(now, ZoneOffset.UTC));

    private static AccountDeletionBlocker blocker(String key) {
        return new AccountDeletionBlocker() {
            @Override
            public String key() {
                return key;
            }

            @Override
            public int defaultSortOrder() {
                return 10;
            }

            @Override
            public String defaultMessageVi() {
                return "Vi";
            }

            @Override
            public String defaultMessageEn() {
                return "En";
            }

            @Override
            public boolean blocks(UUID userId) {
                return false;
            }
        };
    }

    @Test
    void listSeedsMissingAndFiltersUnregisteredRows() {
        UUID editor = UUID.randomUUID();
        AccountDeletionBlocker b = blocker("open_orders");
        when(registry.all()).thenReturn(List.of(b));
        when(registry.find("open_orders")).thenReturn(Optional.of(b));
        when(registry.find("stale")).thenReturn(Optional.empty());
        when(store.findAll()).thenReturn(List.of(
                new Condition("open_orders", true, 10, "Vi", "En", editor, now),
                new Condition("stale", true, 20, "V", "E", null, now)));
        when(users.findEmailsByIds(Set.of(editor))).thenReturn(Map.of(editor, "admin@example.com"));

        List<ConditionView> result = controller.list();

        verify(store).insertMissing(anyList());
        assertThat(result).hasSize(1);
        assertThat(result.get(0).updatedBy()).isEqualTo("admin@example.com");
    }

    @Test
    void updateStripsMessagesAndReturnsUpdatedView() {
        UUID actor = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(actor.toString()).build();
        AccountDeletionBlocker b = blocker("open_orders");
        when(registry.find("open_orders")).thenReturn(Optional.of(b));
        when(registry.all()).thenReturn(List.of(b));
        when(store.update("open_orders", false, 5, "Vi", "En", actor, now)).thenReturn(1);
        when(store.findAll()).thenReturn(List.of(
                new Condition("open_orders", false, 5, "Vi", "En", null, now)));

        ConditionView view = controller.update(jwt, "open_orders", new ConditionUpdate(false, 5, " Vi ", " En "));

        assertThat(view.enabled()).isFalse();
        assertThat(view.updatedBy()).isNull();
    }

    @Test
    void updateThrowsNotFoundWhenUnregisteredOrMissingRow() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(UUID.randomUUID().toString()).build();
        ConditionUpdate body = new ConditionUpdate(true, 1, "Vi", "En");

        when(registry.find("missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller.update(jwt, "missing", body))
                .isInstanceOf(NotFoundException.class);

        when(registry.find("open_orders")).thenReturn(Optional.of(blocker("open_orders")));
        when(registry.all()).thenReturn(List.of());
        when(store.update("open_orders", true, 1, "Vi", "En", UUID.fromString(jwt.getSubject()), now)).thenReturn(0);
        assertThatThrownBy(() -> controller.update(jwt, "open_orders", body))
                .isInstanceOf(NotFoundException.class);

        ConditionUpdate nullMsgs = new ConditionUpdate(true, 1, null, null);
        assertThat(nullMsgs.messageVi()).isNull();
        assertThat(nullMsgs.messageEn()).isNull();
    }
}
