package com.flowcortex.drive.suggestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.drive.domain.DriveRoles.ContentType;
import com.flowcortex.drive.domain.SuggestionProjector.Suggestion;
import com.flowcortex.drive.suggestion.SuggestionResponse.RunOutputView;
import com.flowcortex.drive.suggestion.SuggestionsService.SuggestionView;
import com.flowcortex.drive.web.DriveCaller;
import com.flowcortex.drive.web.DriveCaller.Caller;
import com.flowcortex.media.api.MediaDownload;
import com.flowcortex.workflow.api.RunResultView.Output;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class SuggestionsControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-10T10:00:00Z");
    private static final Instant EXPIRES = NOW.plusSeconds(300);

    @Test
    void listReturnsMappedTextAndMediaSuggestions() {
        DriveCaller driveCaller = mock(DriveCaller.class);
        SuggestionsService service = mock(SuggestionsService.class);
        SuggestionsController controller = new SuggestionsController(driveCaller, service);

        Jwt jwt = mock(Jwt.class);
        Caller caller = new Caller(UUID.randomUUID(), UUID.randomUUID());
        when(driveCaller.require(jwt)).thenReturn(caller);

        UUID runId = UUID.randomUUID();
        Output output = new Output("clip.mp4", "bucket", "key", "video/mp4", 100L);
        Suggestion media = new Suggestion("s1/clip.mp4", ContentType.VIDEO, "clip.mp4", null, false,
                "driver_video", "Dub", "render_video", runId, NOW, 2, output);
        Suggestion text = new Suggestion("s2", ContentType.TEXT, "Hello", "Hello", false, null,
                "Dub", "echo", runId, NOW, 1, null);
        when(service.list(caller.userId(), 20)).thenReturn(List.of(
                new SuggestionView(media, new MediaDownload("https://signed.example/clip.mp4", EXPIRES)),
                new SuggestionView(text, null)));

        ResponseEntity<List<SuggestionResponse>> response = controller.list(jwt, 20);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).hasSize(2);
        SuggestionResponse mediaResp = response.getBody().get(0);
        assertThat(mediaResp.runOutput()).isEqualTo(new RunOutputView(runId, 2, "clip.mp4"));
        assertThat(mediaResp.url()).isEqualTo("https://signed.example/clip.mp4");
        assertThat(mediaResp.urlExpiresAt()).isEqualTo(EXPIRES);
        SuggestionResponse textResp = response.getBody().get(1);
        assertThat(textResp.runOutput()).isNull();
        assertThat(textResp.url()).isNull();
        assertThat(textResp.urlExpiresAt()).isNull();
        assertThat(textResp.textValue()).isEqualTo("Hello");
    }
}
