package com.flowcortex.trash.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.trash.application.TrashItemActions;
import com.flowcortex.trash.application.TrashItemActions.EmptyResult;
import com.flowcortex.trash.application.TrashItemActions.Result;
import com.flowcortex.trash.application.TrashItemActions.Status;
import com.flowcortex.trash.domain.EmptyCursor;
import com.flowcortex.trash.web.dto.TrashBulkView;
import com.flowcortex.trash.web.dto.TrashEmptyRequest;
import com.flowcortex.trash.web.dto.TrashEmptyView;
import com.flowcortex.trash.web.dto.TrashItemsRequest;
import com.flowcortex.trash.web.dto.TrashItemsRequest.Item;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.security.oauth2.jwt.Jwt;

class TrashActionsControllerTest {

    private static final UUID OWNER = UUID.randomUUID();

    private final TrashCaller caller = mock(TrashCaller.class);
    private final TrashItemActions actions = mock(TrashItemActions.class);
    private final MessageSource messages = mock(MessageSource.class);
    private final TrashActionsController controller = new TrashActionsController(caller, actions, messages);
    private final Jwt jwt = mock(Jwt.class);

    @Test
    void restoreAndPurgeRejectInvalidItems() {
        when(caller.require(jwt)).thenReturn(OWNER);

        assertThatThrownBy(() -> controller.restore(jwt, new TrashItemsRequest(null), Locale.ENGLISH))
                .isInstanceOf(TrashInvalidRequestException.class)
                .extracting(e -> ((TrashInvalidRequestException) e).field()).isEqualTo("items");

        assertThatThrownBy(() -> controller.purge(jwt,
                new TrashItemsRequest(Arrays.asList((Item) null)), Locale.ENGLISH))
                .isInstanceOf(TrashInvalidRequestException.class)
                .extracting(e -> ((TrashInvalidRequestException) e).field()).isEqualTo("items");
    }

    @Test
    void singleItemRejectionsMapToExceptionsAndSuccessReturnsView() {
        when(caller.require(jwt)).thenReturn(OWNER);
        TrashItemsRequest single = new TrashItemsRequest(List.of(new Item("doc", "1")));

        when(actions.restoreMany(eq(OWNER), any())).thenReturn(List.of(new Result(Status.SUCCEEDED, null, null)));
        TrashBulkView ok = controller.restore(jwt, single, Locale.ENGLISH);
        assertThat(ok.succeeded()).containsExactly(new Item("doc", "1"));
        assertThat(ok.skipped()).isEmpty();

        when(actions.restoreMany(eq(OWNER), any())).thenReturn(List.of(new Result(Status.NOT_FOUND, null, null)));
        assertThatThrownBy(() -> controller.restore(jwt, single, Locale.ENGLISH))
                .isInstanceOf(NotFoundException.class);

        when(actions.restoreMany(eq(OWNER), any()))
                .thenReturn(List.of(new Result(Status.CONFLICT, "conflict.key", null)));
        assertThatThrownBy(() -> controller.restore(jwt, single, Locale.ENGLISH))
                .isInstanceOf(TrashConflictException.class);

        when(actions.purgeMany(eq(OWNER), any()))
                .thenReturn(List.of(new Result(Status.BLOCKED, "blocked.key", null)));
        assertThatThrownBy(() -> controller.purge(jwt, single, Locale.ENGLISH))
                .isInstanceOf(TrashConflictException.class);

        IllegalStateException boom = new IllegalStateException("boom");
        when(actions.purgeMany(eq(OWNER), any())).thenReturn(List.of(new Result(Status.FAILED, null, boom)));
        assertThatThrownBy(() -> controller.purge(jwt, single, Locale.ENGLISH)).isSameAs(boom);
    }

    @Test
    void multipleItemsReturnSucceededAndSkippedWithLocalizedReason() {
        when(caller.require(jwt)).thenReturn(OWNER);
        TrashItemsRequest batch = new TrashItemsRequest(List.of(
                new Item("doc", "1"),
                new Item("doc", "2"),
                new Item("doc", "3"),
                new Item("doc", "4"),
                new Item("doc", "5")));

        when(actions.restoreMany(eq(OWNER), any())).thenReturn(List.of(
                new Result(Status.SUCCEEDED, null, null),
                new Result(Status.NOT_FOUND, null, null),
                new Result(Status.CONFLICT, "conflict.key", null),
                new Result(Status.BLOCKED, "blocked.key", null),
                new Result(Status.FAILED, null, new RuntimeException("err"))));
        when(messages.getMessage("conflict.key", null, "conflict.key", Locale.ENGLISH)).thenReturn("Name conflict");
        when(messages.getMessage("blocked.key", null, "blocked.key", Locale.ENGLISH)).thenReturn("In use");

        TrashBulkView view = controller.restore(jwt, batch, Locale.ENGLISH);

        assertThat(view.succeeded()).containsExactly(new Item("doc", "1"));
        assertThat(view.skipped()).containsExactly(
                new TrashBulkView.Skipped("doc", "2", "notFound", null),
                new TrashBulkView.Skipped("doc", "3", "conflict", "Name conflict"),
                new TrashBulkView.Skipped("doc", "4", "blocked", "In use"),
                new TrashBulkView.Skipped("doc", "5", "failed", null));
    }

    @Test
    void emptyHandlesNullBodyInvalidCursorAndEncodedNext() {
        when(caller.require(jwt)).thenReturn(OWNER);
        EmptyCursor nextCursor = new EmptyCursor(10, Instant.parse("2026-10-01T00:00:00Z"), UUID.randomUUID());

        when(actions.empty(OWNER, Optional.empty()))
                .thenReturn(new EmptyResult(3, 1, 0, 5, Optional.of(nextCursor)))
                .thenReturn(new EmptyResult(2, 0, 0, 0, Optional.empty()));

        TrashEmptyView first = controller.empty(jwt, null);
        assertThat(first).isEqualTo(new TrashEmptyView(3, 1, 0, 5, nextCursor.encode()));

        TrashEmptyView second = controller.empty(jwt, new TrashEmptyRequest(null));
        assertThat(second).isEqualTo(new TrashEmptyView(2, 0, 0, 0, null));

        assertThatThrownBy(() -> controller.empty(jwt, new TrashEmptyRequest("not-a-valid-cursor")))
                .isInstanceOf(TrashInvalidRequestException.class)
                .extracting(e -> ((TrashInvalidRequestException) e).field()).isEqualTo("next");

        when(actions.empty(OWNER, Optional.of(nextCursor)))
                .thenReturn(new EmptyResult(5, 0, 0, 0, Optional.empty()));
        TrashEmptyView resumed = controller.empty(jwt, new TrashEmptyRequest(nextCursor.encode()));
        assertThat(resumed.purged()).isEqualTo(5);
    }
}
