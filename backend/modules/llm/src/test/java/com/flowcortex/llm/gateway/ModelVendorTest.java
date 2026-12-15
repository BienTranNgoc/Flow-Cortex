package com.flowcortex.llm.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ModelVendorTest {

    @Test
    void theFourArkPrefixesAreArk() {
        assertThat(ModelVendor.of("seed-2-0-mini-260428")).isEqualTo(ModelVendor.ARK);
        assertThat(ModelVendor.of("dola-seed-2-1-turbo-260628")).isEqualTo(ModelVendor.ARK);
        assertThat(ModelVendor.of("deepseek-v4-1-flash-261017")).isEqualTo(ModelVendor.ARK);
        assertThat(ModelVendor.of("glm-5-3-flash-260828")).isEqualTo(ModelVendor.ARK);
    }

    @Test
    void prefixMatchIgnoresCase() {
        assertThat(ModelVendor.of("DeepSeek-v4")).isEqualTo(ModelVendor.ARK);
    }

    @Test
    void everyOtherIdIsGemini() {
        assertThat(ModelVendor.of("gemini-3.8-flash")).isEqualTo(ModelVendor.GEMINI);
        assertThat(ModelVendor.of("learnlm-2.0-flash")).isEqualTo(ModelVendor.GEMINI);
    }

    @Test
    void theTagIsTheLowerCaseVendorName() {
        assertThat(ModelVendor.GEMINI.tag()).isEqualTo("gemini");
        assertThat(ModelVendor.ARK.tag()).isEqualTo("ark");
    }
}
