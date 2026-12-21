package com.flowcortex.drive.backfill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationContext;

class DriveBackfillCommandTest {

    @Test
    void driveBackfillRunnerCreatesApplicationRunnerBean() {
        DriveBackfillCommand command = new DriveBackfillCommand();
        ApplicationRunner runner = command.driveBackfillRunner(mock(DriveBackfill.class),
                mock(ApplicationContext.class), "dry-run", false);

        assertThat(runner).isNotNull();
    }
}
