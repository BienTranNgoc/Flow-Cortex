package com.flowcortex.chat.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.chat.config.ChatMemorySwitch;
import com.flowcortex.chat.memory.MemoryFactStore;
import com.flowcortex.chat.memory.MemoryFactStore.Fact;
import com.flowcortex.chat.web.MemoryController.FactEditBody;
import com.flowcortex.chat.web.MemoryController.FactList;
import com.flowcortex.chat.web.MemoryController.FactView;
import com.flowcortex.chat.web.MemoryController.SettingsBody;
import com.flowcortex.user.api.CurrentUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.json.JsonMapper;

class MemoryControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final MemoryFactStore facts = mock(MemoryFactStore.class);
    private final ChatCaller caller = mock(ChatCaller.class);
    private final ChatMemorySwitch memorySwitch = mock(ChatMemorySwitch.class);
    private final MemoryController controller = new MemoryController(facts, caller, memorySwitch,
            new ChatMemoryProperties(true, Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofSeconds(30), 2,
                    100, 50), JsonMapper.builder().build(), Clock.fixed(NOW, ZoneOffset.UTC));

    private final UUID owner = UUID.randomUUID();
    private final UUID factId = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    @BeforeEach
    void setUp() {
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn(owner);
        when(caller.require(jwt)).thenReturn(user);
    }

    @Test
    void listDeleteOneAndDeleteAllOperateOnOwnerFacts() {
        Fact fact = new Fact(factId, "brand", "Brand", "Acme", NOW);
        when(facts.all(owner)).thenReturn(List.of(fact));
        when(memorySwitch.enabled()).thenReturn(true);

        FactList list = controller.list(jwt);
        assertThat(list.enabled()).isTrue();
        assertThat(list.memberEnabled()).isTrue();
        assertThat(list.factsPerTurn()).isEqualTo(50);
        assertThat(list.items()).containsExactly(new FactView(factId, "other", "Brand", "Acme", "learned", NOW));

        when(facts.deleteOne(owner, factId)).thenReturn(true, false);
        controller.deleteOne(jwt, factId);
        assertThatThrownBy(() -> controller.deleteOne(jwt, factId))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.code()).isEqualTo("chat-memory-fact-not-found"));

        controller.deleteAll(jwt);
        verify(facts).deleteAll(owner);
    }

    @Test
    void theSwitchNeedsAValueAndIsStoredForTheCaller() {
        assertThatThrownBy(() -> controller.saveSettings(jwt, new SettingsBody(null)))
                .isInstanceOfSatisfying(ChatProblemException.class,
                        e -> assertThat(e.fieldErrors()).containsOnlyKeys("enabled"));
        verify(facts, never()).setRemembering(any(), anyBoolean());

        assertThat(controller.saveSettings(jwt, new SettingsBody(false)).enabled()).isFalse();
        verify(facts).setRemembering(owner, false);
    }

    @Test
    void aFactOrVersionThatIsNotTheCallersAnswersNotFound() {
        when(facts.edit(eq(owner), eq(factId), any())).thenReturn(Optional.empty());
        when(facts.versions(owner, factId)).thenReturn(Optional.empty());
        when(facts.restore(owner, factId, 1)).thenReturn(Optional.empty());

        assertThat(codeOf(() -> controller.edit(jwt, factId, new FactEditBody("brand", "Brand", "Acme"))))
                .isEqualTo("chat-memory-fact-not-found");
        assertThat(codeOf(() -> controller.versions(jwt, factId))).isEqualTo("chat-memory-fact-not-found");
        assertThat(codeOf(() -> controller.restore(jwt, factId, 1))).isEqualTo("chat-memory-version-not-found");
    }

    private static String codeOf(ThrowingCallable call) {
        return ((ChatProblemException) catchThrowable(call)).code();
    }
}
