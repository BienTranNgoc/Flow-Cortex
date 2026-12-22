package com.flowcortex.connector.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.connector.application.http.HttpConnectorService;
import com.flowcortex.connector.application.http.HttpConnectorService.SaveCommand;
import com.flowcortex.connector.application.http.HttpConnectorService.Saved;
import com.flowcortex.connector.application.http.HttpConnectorService.Summary;
import com.flowcortex.connector.web.HttpConnectorController.SaveRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class HttpConnectorControllerTest {

    private final HttpConnectorService service = mock(HttpConnectorService.class);
    private final ConnectorMember member = mock(ConnectorMember.class);
    private final HttpConnectorController controller = new HttpConnectorController(service, member);
    private final UUID memberId = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    @Test
    void saveAndListDelegateToServiceAndRedactRequestToString() {
        when(member.id(jwt)).thenReturn(memberId);
        SaveRequest request = new SaveRequest("notion", "Notion", "bearer", "secret_tok",
                "https://api.notion.com", null, null, Map.of("Notion-Version", "2022-06-28"));
        SaveCommand command = new SaveCommand("notion", "Notion", "bearer", "secret_tok",
                "https://api.notion.com", null, null, Map.of("Notion-Version", "2022-06-28"));
        Saved saved = new Saved("notion", "Notion", "bearer", "https://api.notion.com");
        Summary summary = new Summary("notion", "Notion", "bearer", "https://api.notion.com", null, null,
                List.of("Notion-Version"));
        when(service.save(memberId, command)).thenReturn(saved);
        when(service.list(memberId)).thenReturn(List.of(summary));

        assertThat(controller.save(jwt, request)).isEqualTo(saved);
        assertThat(controller.list(jwt)).containsExactly(summary);
        assertThat(request.toString()).isEqualTo("SaveRequest[key=notion]");
    }
}
