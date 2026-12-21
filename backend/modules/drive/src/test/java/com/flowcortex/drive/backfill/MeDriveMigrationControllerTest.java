package com.flowcortex.drive.backfill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.drive.backfill.DriveBackfillRepository.Record;
import com.flowcortex.drive.backfill.DriveMigrationResponse.Counts;
import com.flowcortex.drive.web.DriveCaller;
import com.flowcortex.drive.web.DriveCaller.Caller;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class MeDriveMigrationControllerTest {

    private static final Instant MIGRATED_AT = Instant.parse("2026-11-10T10:00:00Z");

    @Test
    void getReturnsMigrationRecordOrNullFieldsWhenAbsent() {
        DriveCaller driveCaller = mock(DriveCaller.class);
        DriveBackfillRepository backfills = mock(DriveBackfillRepository.class);
        MeDriveMigrationController controller = new MeDriveMigrationController(driveCaller, backfills);

        Jwt jwt = mock(Jwt.class);
        Caller caller = new Caller(UUID.randomUUID(), UUID.randomUUID());
        when(driveCaller.require(jwt)).thenReturn(caller);

        when(backfills.find(caller.spaceId())).thenReturn(Optional.of(new Record(MIGRATED_AT, 4, 9)));
        ResponseEntity<DriveMigrationResponse> present = controller.get(jwt);
        assertThat(present.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(present.getBody()).isEqualTo(new DriveMigrationResponse(MIGRATED_AT, new Counts(4, 9)));

        when(backfills.find(caller.spaceId())).thenReturn(Optional.empty());
        ResponseEntity<DriveMigrationResponse> absent = controller.get(jwt);
        assertThat(absent.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(absent.getBody()).isEqualTo(new DriveMigrationResponse(null, null));
    }
}
