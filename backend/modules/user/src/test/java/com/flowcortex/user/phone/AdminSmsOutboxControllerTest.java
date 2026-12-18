package com.flowcortex.user.phone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.user.phone.AdminSmsOutboxController.SmsOutboxEntryResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class AdminSmsOutboxControllerTest {

    @Test
    void listMapsOutboxEntriesInOrder() {
        SmsOutboxRepository repo = mock(SmsOutboxRepository.class);
        AdminSmsOutboxController controller = new AdminSmsOutboxController(repo);
        UUID id = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-10-16T08:00:00Z");
        SmsOutboxEntry entry = new SmsOutboxEntry(id, "+84912345678", "Code: 123456", createdAt);

        when(repo.findAllByOrderByCreatedAtDesc(PageRequest.of(0, 20))).thenReturn(List.of(entry));

        ResponseEntity<List<SmsOutboxEntryResponse>> response = controller.list(20);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsExactly(
                new SmsOutboxEntryResponse(id, "+84912345678", "Code: 123456", createdAt));
    }
}
