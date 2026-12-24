package com.flowcortex.drive.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ContentTypeTest {

    @Test
    void onlyTheLowercaseNameIsAWireValue() {
        assertThat(ContentType.fromWire("document")).isEmpty();
        assertThat(ContentType.fromWire("IMAGE")).isEmpty();
        assertThat(ContentType.fromWire(null)).isEmpty();
        assertThat(ContentType.fromWire("image")).contains(ContentType.IMAGE);
        assertThat(ContentType.IMAGE.wire()).isEqualTo("image");
    }
}
