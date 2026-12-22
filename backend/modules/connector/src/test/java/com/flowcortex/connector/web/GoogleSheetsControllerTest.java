package com.flowcortex.connector.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.connector.api.GoogleSheets;
import com.flowcortex.connector.api.SheetModels.Preview;
import com.flowcortex.connector.api.SheetModels.SpreadsheetPage;
import com.flowcortex.connector.api.SheetModels.Tabs;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class GoogleSheetsControllerTest {

    private final GoogleSheets sheets = mock(GoogleSheets.class);
    private final ConnectorMember member = mock(ConnectorMember.class);
    private final GoogleSheetsController controller = new GoogleSheetsController(sheets, member);
    private final UUID memberId = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    @Test
    void listTabsAndPreviewParseParamsAndDelegateToGoogleSheets() {
        when(member.id(jwt)).thenReturn(memberId);
        SpreadsheetPage page = new SpreadsheetPage(List.of(), null);
        Tabs tabs = new Tabs("s1", "Sales", List.of());
        Preview preview = new Preview("s1", "Sheet1", "Sheet1!A1:B2", List.of("A"), List.of());

        when(sheets.listSpreadsheets(memberId, "sales", 50, "c1")).thenReturn(page);
        when(sheets.listTabs(memberId, "s1")).thenReturn(tabs);
        when(sheets.preview(memberId, "s1", "Sheet1", "A1:B2", 5, true)).thenReturn(preview);

        assertThat(controller.list(jwt, "sales", null, "c1")).isEqualTo(page);
        assertThat(controller.tabs(jwt, "s1")).isEqualTo(tabs);
        assertThat(controller.preview(jwt, "s1", "Sheet1", "A1:B2", null, null)).isEqualTo(preview);
    }
}
