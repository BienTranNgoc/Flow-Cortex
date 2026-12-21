package com.flowcortex.chat.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.config.ChatMemorySwitch;
import com.flowcortex.chat.memory.MemoryFactStore;
import com.flowcortex.chat.memory.MemoryFactStore.Fact;
import com.flowcortex.chat.web.MemoryController.FactList;
import com.flowcortex.chat.web.MemoryController.FactView;
import com.flowcortex.user.api.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class MemoryControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final MemoryFactStore facts = mock(MemoryFactStore.class);
    private final ChatCaller caller = mock(ChatCaller.class);
    private final ChatMemorySwitch memorySwitch = mock(ChatMemorySwitch.class);
    private final MemoryController controller = new MemoryController(facts, caller, memorySwitch);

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
        assertThat(list.items()).containsExactly(new FactView(factId, "Brand", "Acme", NOW));

        when(facts.deleteOne(owner, factId)).thenReturn(true, false);
        controller.deleteOne(jwt, factId);
        assertThatThrownBy(() -> controller.deleteOne(jwt, factId))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.code()).isEqualTo("chat-memory-fact-not-found"));

        controller.deleteAll(jwt);
        verify(facts).deleteAll(owner);
    }
}
