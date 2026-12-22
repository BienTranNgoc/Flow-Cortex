package com.flowcortex.user.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.RequestLocale;
import com.flowcortex.user.infrastructure.AppUserRepository;
import com.flowcortex.user.infrastructure.UserEmail;
import com.flowcortex.user.infrastructure.UserName;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;

class UserDirectoryImplTest {

    private final AppUserRepository repository = mock(AppUserRepository.class);
    private final MessageSource messages = mock(MessageSource.class);
    private final RequestLocale locale = mock(RequestLocale.class);
    private final UserDirectoryImpl directory = new UserDirectoryImpl(repository, messages, locale);

    @Test
    void aMemberWithNoNameToShowIsANeutralWordInTheReadersLanguage() {
        UUID named = UUID.randomUUID();
        UUID unnamed = UUID.randomUUID();
        Set<UUID> ids = Set.of(named, unnamed);
        when(locale.current()).thenReturn(Locale.of("vi"));
        when(messages.getMessage("user.unnamed", null, Locale.of("vi"))).thenReturn("Một thành viên");
        when(repository.findPublicNamesByIdIn(ids)).thenReturn(List.of(
                new UserName(named, "Ann"), new UserName(unnamed, null)));

        assertThat(directory.findNamesByIds(ids)).containsOnly(
                Map.entry(named, "Ann"), Map.entry(unnamed, "Một thành viên"));
    }

    @Test
    void findEmailsByIdsReadsOnlyIdsAndEmailsInOneLookupAndLeavesUnknownIdsOut() {
        UUID active = UUID.randomUUID();
        UUID suspended = UUID.randomUUID();
        UUID unknown = UUID.randomUUID();
        Set<UUID> ids = Set.of(active, suspended, unknown);
        when(repository.findEmailsByIdIn(ids)).thenReturn(List.of(
                new UserEmail(active, "active@example.com"), new UserEmail(suspended, "suspended@example.com")));

        Map<UUID, String> emails = directory.findEmailsByIds(ids);

        assertThat(emails).containsOnly(
                Map.entry(active, "active@example.com"),
                Map.entry(suspended, "suspended@example.com"));
        verify(repository).findEmailsByIdIn(ids);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void findEmailsByIdsWithNoIdsQueriesNothing() {
        assertThat(directory.findEmailsByIds(List.of())).isEmpty();

        verifyNoInteractions(repository);
    }
}
