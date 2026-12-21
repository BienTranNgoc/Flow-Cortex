package com.flowcortex.entity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MachineSourceTest {

    @Test
    void wireAndParseCoverAllSourcesAndUnknownValues() {
        assertThat(MachineSource.AI_INFERRED.wire()).isEqualTo("ai_inferred");
        assertThat(MachineSource.parse("ai_inferred")).contains(MachineSource.AI_INFERRED);
        assertThat(MachineSource.parse("user_confirmed")).contains(MachineSource.USER_CONFIRMED);
        assertThat(MachineSource.parse("studio")).contains(MachineSource.STUDIO);
        assertThat(MachineSource.parse("unknown")).isEmpty();
        assertThat(MachineSource.parse(null)).isEmpty();
    }

    @Test
    void itemErrorCodeMessageKeyPrefixesWireValue() {
        assertThat(ItemErrorCode.ASSET_NOT_FOUND.messageKey()).isEqualTo("entity.items.assetNotFound");
        assertThat(ItemErrorCode.DUPLICATE_ASSET.wire()).isEqualTo("duplicateAsset");
    }
}
