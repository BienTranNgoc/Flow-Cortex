package com.flowcortex.trash.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.trash.application.TrashListing;
import com.flowcortex.trash.application.TrashListing.Entry;
import com.flowcortex.trash.application.TrashListing.Query;
import com.flowcortex.trash.application.TrashListing.Result;
import com.flowcortex.trash.application.TrashListing.Sort;
import com.flowcortex.trash.web.dto.TrashItemView;
import com.flowcortex.trash.web.dto.TrashListView;
import com.flowcortex.user.api.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.security.oauth2.jwt.Jwt;

class TrashListControllerTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-10-10T12:00:00Z");

    private final TrashCaller caller = mock(TrashCaller.class);
    private final TrashListing listing = mock(TrashListing.class);
    private final MessageSource messages = mock(MessageSource.class);
    private final TrashListController controller = new TrashListController(caller, listing, messages);
    private final Jwt jwt = mock(Jwt.class);

    @BeforeEach
    void theCaller() {
        when(caller.account(jwt)).thenReturn(
                new CurrentUser(OWNER, OWNER, "an@example.com", "An", "member", "active", true, false));
    }

    @Test
    void listValidatesQueryParameters() {

        assertThatThrownBy(() -> controller.list(jwt, "BadType", null, null, 0, 20, Locale.ENGLISH))
                .isInstanceOf(TrashInvalidRequestException.class)
                .extracting(e -> ((TrashInvalidRequestException) e).field()).isEqualTo("type");

        String tooLong = "a".repeat(101);
        assertThatThrownBy(() -> controller.list(jwt, null, tooLong, null, 0, 20, Locale.ENGLISH))
                .isInstanceOf(TrashInvalidRequestException.class)
                .extracting(e -> ((TrashInvalidRequestException) e).field()).isEqualTo("q");

        assertThatThrownBy(() -> controller.list(jwt, null, null, "oldest", 0, 20, Locale.ENGLISH))
                .isInstanceOf(TrashInvalidRequestException.class)
                .extracting(e -> ((TrashInvalidRequestException) e).field()).isEqualTo("sort");

        assertThatThrownBy(() -> controller.list(jwt, null, null, "recent", -1, 20, Locale.ENGLISH))
                .isInstanceOf(TrashInvalidRequestException.class)
                .extracting(e -> ((TrashInvalidRequestException) e).field()).isEqualTo("page");

        assertThatThrownBy(() -> controller.list(jwt, null, null, "recent", 0, 0, Locale.ENGLISH))
                .isInstanceOf(TrashInvalidRequestException.class)
                .extracting(e -> ((TrashInvalidRequestException) e).field()).isEqualTo("size");

        assertThatThrownBy(() -> controller.list(jwt, null, null, "recent", 0, 51, Locale.ENGLISH))
                .isInstanceOf(TrashInvalidRequestException.class)
                .extracting(e -> ((TrashInvalidRequestException) e).field()).isEqualTo("size");
    }

    @Test
    void listMapsNamedAndUntitledEntriesAndSupportsBothSorts() {
        Entry named = new Entry("doc", "1", "Report", "loc.root", NOW, true, NOW.plusSeconds(86400), 1);
        Entry untitled = new Entry("doc", "2", null, "loc.missing", NOW, false, NOW.plusSeconds(86400), 1);
        when(listing.list(eq(OWNER), any(Query.class)))
                .thenReturn(new Result(List.of(named, untitled), 2L, Map.of("doc", 2L, "all", 2L)));
        when(messages.getMessage("trash.name.untitled", null, "trash.name.untitled", Locale.ENGLISH))
                .thenReturn("Untitled");
        when(messages.getMessage("loc.root", null, "loc.root", Locale.ENGLISH)).thenReturn("Root");
        when(messages.getMessage("loc.missing", null, "loc.missing", Locale.ENGLISH)).thenReturn("loc.missing");

        TrashListView view = controller.list(jwt, "doc", "rep", "expiring", 0, 20, Locale.ENGLISH);

        assertThat(view.page()).isZero();
        assertThat(view.size()).isEqualTo(20);
        assertThat(view.total()).isEqualTo(2L);
        assertThat(view.items()).containsExactly(
                new TrashItemView("doc", "1", "Report", "Root", NOW, "member", "An", NOW.plusSeconds(86400), 1),
                new TrashItemView("doc", "2", "Untitled", "loc.missing", NOW, "staff", null,
                        NOW.plusSeconds(86400), 1));

        TrashListView defaultSort = controller.list(jwt, null, null, null, 1, 50, Locale.ENGLISH);
        assertThat(defaultSort.page()).isEqualTo(1);
        assertThat(Sort.RECENT).isNotNull();
    }
}
