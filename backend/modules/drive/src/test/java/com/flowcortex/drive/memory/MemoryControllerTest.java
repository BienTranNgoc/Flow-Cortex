package com.flowcortex.drive.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.drive.memory.MemoryResultRepository.Flag;
import com.flowcortex.drive.web.DriveCaller;
import com.flowcortex.drive.web.DriveCaller.Caller;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class MemoryControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");

    private final DriveCaller driveCaller = mock(DriveCaller.class);
    private final MemoryService memoryService = mock(MemoryService.class);
    private final MemoryController controller = new MemoryController(driveCaller, memoryService,
            Clock.fixed(NOW, ZoneOffset.UTC));

    private final Jwt jwt = mock(Jwt.class);
    private final Caller caller = new Caller(UUID.randomUUID(), UUID.randomUUID());

    @BeforeEach
    void setUp() {
        when(driveCaller.require(jwt)).thenReturn(caller);
    }

    @Test
    void listReturnsServiceResponseWhenFilterValid() {
        MemoryListResponse body = new MemoryListResponse(List.of(), 0, 0, 20, List.of(),
                new MemoryListResponse.SizeBuckets(0, 0, 0));
        when(memoryService.list(eq(caller.spaceId()), any())).thenReturn(body);

        ResponseEntity<MemoryListResponse> response = controller.list(jwt, "hello", List.of("text"), "7d",
                null, null, List.of("lt1mb"), "newest", 0, 20);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isSameAs(body);
    }

    @Test
    void listThrowsMemoryRequestExceptionWhenFilterInvalid() {
        assertThatThrownBy(() -> controller.list(jwt, null, List.of("bad"), "invalid", null, null, null, null, 0, 20))
                .isInstanceOfSatisfying(MemoryRequestException.class, e -> {
                    assertThat(e.errors()).containsEntry("type", "drive.value.invalid")
                            .containsEntry("time", "drive.value.invalid");
                    assertThat(e.getMessage()).contains("type", "time");
                });

        verifyNoInteractions(memoryService);
    }

    @Test
    void textDelegatesToService() {
        UUID id = UUID.randomUUID();
        MemoryTextResponse body = new MemoryTextResponse("Full text");
        when(memoryService.text(caller.spaceId(), caller.userId(), id)).thenReturn(body);

        ResponseEntity<MemoryTextResponse> response = controller.text(jwt, id);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isSameAs(body);
    }

    @Test
    void pinUnpinAndHideSetExpectedFlagsAndReturnNoContent() {
        UUID id = UUID.randomUUID();

        assertThat(controller.pin(jwt, id).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(memoryService).setFlag(caller.spaceId(), id, Flag.PINNED, true);

        assertThat(controller.unpin(jwt, id).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(memoryService).setFlag(caller.spaceId(), id, Flag.PINNED, false);

        assertThat(controller.hide(jwt, id).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(memoryService).setFlag(caller.spaceId(), id, Flag.HIDDEN, true);
    }
}
