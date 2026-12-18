package com.flowcortex.user.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.activity.UserActivityService.ActivityPage;
import com.flowcortex.user.api.ActivityCursor;
import com.flowcortex.user.api.UserActivityItem;
import com.flowcortex.user.api.UserActivitySource;
import com.flowcortex.user.api.UserService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UserActivityServiceTest {

    private static final Instant T = Instant.parse("2026-11-24T10:00:00Z");

    private final UserService userService = mock(UserService.class);
    private final UserActivitySource sourceA = mock(UserActivitySource.class);
    private final UserActivitySource sourceB = mock(UserActivitySource.class);
    private final UserActivityService service = new UserActivityService(userService, List.of(sourceA, sourceB));

    @Test
    void pageReturnsEncodedNextCursorWhenMoreItemsExist() {
        UUID callerId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UserActivityItem item1 = new UserActivityItem(UUID.randomUUID(), "auth", "auth.login", "user",
                null, null, null, null, null, T);
        UserActivityItem item2 = new UserActivityItem(UUID.randomUUID(), "admin_action", "user.edit", "admin",
                "Admin", "user", accountId.toString(), "label", "success", T.minusSeconds(10));

        when(sourceA.page(accountId, null, 2)).thenReturn(List.of(item1));
        when(sourceB.page(accountId, null, 2)).thenReturn(List.of(item2));

        ActivityPage page = service.page(callerId, accountId, null, 1);

        verify(userService).getUser(callerId, accountId);
        assertThat(page.items()).containsExactly(item1);
        assertThat(page.nextCursor()).isEqualTo(new ActivityCursor(T, "auth", item1.id()).encode());
    }

    @Test
    void pageReturnsNullNextCursorOnLastPage() {
        UUID callerId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        UserActivityItem item = new UserActivityItem(UUID.randomUUID(), "auth", "auth.login", "user",
                null, null, null, null, null, T);

        when(sourceA.page(accountId, null, 11)).thenReturn(List.of(item));
        when(sourceB.page(accountId, null, 11)).thenReturn(List.of());

        ActivityPage page = service.page(callerId, accountId, null, 10);

        assertThat(page.items()).containsExactly(item);
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void pageThrowsWhenCallerCannotSeeAccount() {
        UUID callerId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        when(userService.getUser(callerId, accountId)).thenThrow(new NotFoundException(new LocalizedMessage("missing")));

        assertThatThrownBy(() -> service.page(callerId, accountId, null, 10))
                .isInstanceOf(NotFoundException.class);
        verifyNoInteractions(sourceA, sourceB);
    }
}
