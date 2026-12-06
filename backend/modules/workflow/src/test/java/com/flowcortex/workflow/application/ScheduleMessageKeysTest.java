package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.application.ScheduleRefusals.PauseReason;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;

/** The keys the tick stores or sends exist, in English and in Vietnamese. */
class ScheduleMessageKeysTest {

    private static Properties bundle(String file) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = ScheduleMessageKeysTest.class.getResourceAsStream("/i18n/" + file)) {
            assertThat(in).as(file).isNotNull();
            properties.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return properties;
    }

    @Test
    void everyPauseReasonHasABodyKeyInBothBundles() throws IOException {
        for (String file : List.of("messages.properties", "messages_vi.properties")) {
            Properties bundle = bundle(file);
            for (PauseReason reason : PauseReason.values()) {
                assertThat(bundle.getProperty(ScheduleNotices.pausedBody(reason))).as(file + " " + reason).isNotBlank();
                assertThat(bundle.getProperty("workflow.schedule.pauseReason." + reason.wire())).as(file + " " + reason)
                        .isNotBlank();
            }
        }
    }

    @Test
    void titleAndFailedAndInterruptedKeysExist() throws IOException {
        for (String file : List.of("messages.properties", "messages_vi.properties")) {
            Properties bundle = bundle(file);
            for (String key : List.of(ScheduleNotices.PAUSED_TITLE, ScheduleNotices.FAILED_TITLE,
                    ScheduleNotices.FAILED_BODY, ScheduleNotices.INTERRUPTED_BODY)) {
                assertThat(bundle.getProperty(key)).as(file + " " + key).isNotBlank();
            }
        }
    }

    @Test
    void theBodyOfWorkflowUnavailableHasNoPlaceholder() throws IOException {
        for (String file : List.of("messages.properties", "messages_vi.properties")) {
            assertThat(bundle(file).getProperty(ScheduleNotices.pausedBody(PauseReason.WORKFLOW_UNAVAILABLE)))
                    .doesNotContain("{0}");
        }
    }

    @Test
    void everyOtherBodyNamesTheWorkflow() throws IOException {
        for (PauseReason reason : PauseReason.values()) {
            if (reason != PauseReason.WORKFLOW_UNAVAILABLE) {
                assertThat(bundle("messages.properties").getProperty(ScheduleNotices.pausedBody(reason)))
                        .contains("{0}");
            }
        }
    }
}
