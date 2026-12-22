package com.flowcortex.trash.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.flowcortex.trash.api.TrashRecord;
import com.flowcortex.trash.infrastructure.TrashEntryStore;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class TrashBinImplTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID DELETER = UUID.randomUUID();

    private final TrashEntryStore store = mock(TrashEntryStore.class);
    private final TrashBinImpl bin = new TrashBinImpl(store);

    @AfterEach
    void clearTransactionFlag() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void recordAndForgetRequireActiveTransaction() {
        TrashRecord record = new TrashRecord("doc", "item-1", OWNER, DELETER, "Doc", "loc.root");

        assertThatThrownBy(() -> bin.record(record))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TrashBin.record");
        assertThatThrownBy(() -> bin.forget("doc", "item-1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TrashBin.forget");
    }

    @Test
    void recordValidatesEveryField() {
        TransactionSynchronizationManager.setActualTransactionActive(true);

        assertThatThrownBy(() -> bin.record(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bin.record(new TrashRecord("Bad", "item-1", OWNER, DELETER, "n", "loc.root")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bin.record(new TrashRecord("doc", "bad id!", OWNER, DELETER, "n", "loc.root")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bin.record(new TrashRecord("doc", "item-1", OWNER, DELETER, "n", "bad loc!")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bin.record(new TrashRecord("doc", "item-1", null, DELETER, "n", "loc.root")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bin.record(new TrashRecord("doc", "item-1", OWNER, null, "n", "loc.root")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void recordNormalizesNameAndDelegatesToStore() {
        TransactionSynchronizationManager.setActualTransactionActive(true);

        TrashRecord named = new TrashRecord("doc", "item-1", OWNER, DELETER, "  Báo cáo  ", "loc.root");
        bin.record(named);
        verify(store).upsert(named, "Báo cáo", "bao cao");

        TrashRecord untitled = new TrashRecord("doc", "item-2", OWNER, DELETER, "   ", "loc.root");
        bin.record(untitled);
        verify(store).upsert(untitled, null, "");
    }

    @Test
    void forgetDeletesEntryFromStore() {
        TransactionSynchronizationManager.setActualTransactionActive(true);

        bin.forget("doc", "item-1");

        verify(store).deleteByItem("doc", "item-1");
    }
}
