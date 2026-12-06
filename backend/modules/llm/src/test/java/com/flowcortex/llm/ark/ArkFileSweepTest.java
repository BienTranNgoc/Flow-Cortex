package com.flowcortex.llm.ark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.flowcortex.llm.ark.ArkFileLedger.Entry;
import com.flowcortex.llm.ark.ArkFiles.Delete;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;

class ArkFileSweepTest {

    private static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");
    private static final Instant LATER = NOW.plusSeconds(3600);
    private static final Instant EARLIER = NOW.minusSeconds(3600);

    private final ArkFileLedger ledger = mock(ArkFileLedger.class);
    private final ArkFiles files = mock(ArkFiles.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Logger sweepLogger;

    @BeforeEach
    void captureLogs() {
        sweepLogger = (Logger) LoggerFactory.getLogger(ArkFileSweep.class);
        logs.start();
        sweepLogger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        sweepLogger.detachAppender(logs);
    }

    private ArkFileSweep sweep(String key) {
        return new ArkFileSweep(ledger, files, new ArkProperties(key, null, null), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private void rows(Entry... entries) {
        when(ledger.oldest(500)).thenReturn(List.of(entries));
    }

    private void deleteAnswers(String fileId, Delete result) {
        when(files.delete(eq(fileId), any(Duration.class))).thenReturn(result);
    }

    @Test
    void aDeletableRowIsRemoved() {
        rows(new Entry("f1", LATER));
        deleteAnswers("f1", Delete.DELETED);

        sweep("k").run();

        verify(ledger).remove("f1");
    }

    @Test
    void anExpiredFailingRowIsRemovedWithAWarn() {
        rows(new Entry("f2", EARLIER));
        deleteAnswers("f2", Delete.UNAVAILABLE);

        sweep("k").run();

        verify(ledger).remove("f2");
        assertThat(logs.list).filteredOn(event -> event.getLevel() == Level.WARN)
                .anyMatch(event -> event.getFormattedMessage().contains("expired"))
                .noneMatch(event -> event.getFormattedMessage().contains("f2"));
    }

    @Test
    void anUnexpiredFailingRowStays() {
        rows(new Entry("f3", LATER), new Entry("f4", LATER));
        deleteAnswers("f3", Delete.REJECTED);
        deleteAnswers("f4", Delete.DELETED);

        sweep("k").run();

        verify(ledger, never()).remove("f3");
        verify(ledger).remove("f4");
    }

    @Test
    void atMostFiveHundredRowsPerPassOldestFirst() {
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            entries.add(new Entry("f" + i, LATER));
            deleteAnswers("f" + i, Delete.DELETED);
        }
        when(ledger.oldest(500)).thenReturn(entries);

        sweep("k").run();

        verify(ledger).oldest(500);
        InOrder order = inOrder(files);
        for (Entry entry : entries) {
            order.verify(files).delete(eq(entry.fileId()), any(Duration.class));
        }
        verify(ledger, times(500)).remove(anyString());
    }

    @Test
    void anUnreachableArkEndsThePassEarly() {
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            entries.add(new Entry("f" + i, LATER));
        }
        when(ledger.oldest(500)).thenReturn(entries);
        when(files.delete(anyString(), any(Duration.class))).thenReturn(Delete.UNAVAILABLE);

        sweep("k").run();

        verify(files, times(1)).delete(anyString(), any(Duration.class));
        verify(ledger, never()).remove(anyString());
    }

    @Test
    void expiredRowsBehindAnEarlyEndAreDroppedWithoutARequest() {
        rows(new Entry("f1", LATER), new Entry("f2", EARLIER), new Entry("f3", LATER));
        deleteAnswers("f1", Delete.UNAVAILABLE);

        sweep("k").run();

        verify(files, times(1)).delete(anyString(), any(Duration.class));
        verify(ledger).remove("f2");
        verify(ledger, never()).remove("f1");
        verify(ledger, never()).remove("f3");
    }

    @Test
    void withoutAKeyNothingIsSent() {
        sweep("").run();

        verifyNoInteractions(files, ledger);
    }

    @Test
    void nameAndIntervalAreTheClusterSchedule() {
        ArkFileSweep sweep = sweep("k");

        assertThat(sweep.name()).isEqualTo("llm.ark-file-sweep");
        assertThat(sweep.interval()).isEqualTo(Duration.ofMinutes(30));
    }
}
