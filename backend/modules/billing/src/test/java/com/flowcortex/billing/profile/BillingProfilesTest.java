package com.flowcortex.billing.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.UnprocessableEntityException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class BillingProfilesTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OLDEST = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private final BillingProfileRepository repo = mock(BillingProfileRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final BillingProfiles service = new BillingProfiles(repo, clock);
    private final ObjectMapper mapper = new ObjectMapper();

    private static BillingProfile profile(UUID id, boolean isDefault) {
        return new BillingProfile(id, "personal", "Nguyen Van A", null, "012345678901",
                "123 Le Loi, Q1", "a@example.com", isDefault, NOW, NOW);
    }

    @Test
    void readsDelegateToRepository() {
        BillingProfile p = profile(ID, true);
        when(repo.list(USER)).thenReturn(List.of(p));
        when(repo.find(USER, ID)).thenReturn(Optional.of(p));
        when(repo.findDefault(USER)).thenReturn(Optional.of(p));

        assertThat(service.list(USER)).containsExactly(p);
        assertThat(service.find(USER, ID)).contains(p);
        assertThat(service.findDefault(USER)).contains(p);
    }

    @Test
    void createMakesFirstProfileDefaultAndRespectsLimitAndValidation() throws Exception {
        String validJson = """
                {"type":"personal","legalName":"Nguyen Van A","personalIdNumber":"012345678901",
                 "address":"123 Le Loi","email":"a@example.com","isDefault":false}
                """;
        when(repo.count(USER)).thenReturn(0);
        when(repo.find(eq(USER), any(UUID.class))).thenReturn(Optional.of(profile(ID, true)));

        BillingProfile created = service.create(USER, mapper.readTree(validJson));
        assertThat(created.isDefault()).isTrue();
        verify(repo).lock(USER);
        verify(repo).insert(eq(USER), any(UUID.class), any(ProfileFields.class), eq(NOW));
        verify(repo).clearDefault(USER, NOW);
        verify(repo).markDefault(eq(USER), any(UUID.class), eq(NOW));

        when(repo.count(USER)).thenReturn(1);
        when(repo.find(eq(USER), any(UUID.class))).thenReturn(Optional.of(profile(ID, false)));
        service.create(USER, mapper.readTree(validJson));
        verify(repo).clearDefault(USER, NOW);

        String makeDefaultJson = """
                {"type":"personal","legalName":"Nguyen Van A","personalIdNumber":"012345678901",
                 "address":"123 Le Loi","isDefault":true}
                """;
        service.create(USER, mapper.readTree(makeDefaultJson));

        when(repo.count(USER)).thenReturn(BillingProfiles.MAX_PER_MEMBER);
        assertThatThrownBy(() -> service.create(USER, mapper.readTree(validJson)))
                .isInstanceOf(UnprocessableEntityException.class);

        assertThatThrownBy(() -> service.create(USER, mapper.readTree("{\"type\":\"personal\"}")))
                .isInstanceOf(UnprocessableEntityException.class);
    }

    @Test
    void updateHandlesMissingInvalidDefaultToggleAndNoToggle() throws Exception {
        when(repo.find(USER, ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.update(USER, ID, mapper.readTree("{}")))
                .isInstanceOf(BillingProfileNotFoundException.class);

        BillingProfile nonDefault = profile(ID, false);
        BillingProfile nowDefault = profile(ID, true);
        when(repo.find(USER, ID)).thenReturn(Optional.of(nonDefault), Optional.of(nowDefault));
        BillingProfile updated = service.update(USER, ID, mapper.readTree("{\"isDefault\":true}"));
        assertThat(updated.isDefault()).isTrue();
        verify(repo).clearDefault(USER, NOW);
        verify(repo).markDefault(USER, ID, NOW);

        when(repo.find(USER, ID)).thenReturn(Optional.of(nowDefault), Optional.of(nowDefault));
        service.update(USER, ID, mapper.readTree("{\"isDefault\":true}"));
        service.update(USER, ID, mapper.readTree("{\"address\":\"456 Tran Hung Dao\"}"));
    }

    @Test
    void setDefaultHandlesMissingAlreadyDefaultAndPromote() {
        when(repo.find(USER, ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.setDefault(USER, ID))
                .isInstanceOf(BillingProfileNotFoundException.class);

        BillingProfile already = profile(ID, true);
        when(repo.find(USER, ID)).thenReturn(Optional.of(already));
        assertThat(service.setDefault(USER, ID)).isSameAs(already);
        verify(repo, never()).clearDefault(any(), any());

        BillingProfile notDef = profile(ID, false);
        when(repo.find(USER, ID)).thenReturn(Optional.of(notDef), Optional.of(already));
        assertThat(service.setDefault(USER, ID)).isSameAs(already);
        verify(repo).clearDefault(USER, NOW);
        verify(repo).markDefault(USER, ID, NOW);
    }

    @Test
    void deletePromotesOldestOnlyWhenDeletedWasDefault() {
        when(repo.find(USER, ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.delete(USER, ID))
                .isInstanceOf(BillingProfileNotFoundException.class);

        when(repo.find(USER, ID)).thenReturn(Optional.of(profile(ID, false)));
        service.delete(USER, ID);
        verify(repo).delete(USER, ID);
        verify(repo, never()).oldestId(USER);

        when(repo.find(USER, ID)).thenReturn(Optional.of(profile(ID, true)));
        when(repo.oldestId(USER)).thenReturn(Optional.of(OLDEST));
        service.delete(USER, ID);
        verify(repo).markDefault(USER, OLDEST, NOW);

        when(repo.oldestId(USER)).thenReturn(Optional.empty());
        service.delete(USER, ID);
    }
}
