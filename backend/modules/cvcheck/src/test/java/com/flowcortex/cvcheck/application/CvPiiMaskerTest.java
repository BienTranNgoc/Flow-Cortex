package com.flowcortex.cvcheck.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class CvPiiMaskerTest {

    @Test
    void masksEmailAddresses() {
        assertThat(CvPiiMasker.mask("Email: an.nguyen+cv@example.com now"))
                .isEqualTo("Email: [EMAIL_REDACTED] now");
    }

    @Test
    void masksPhoneNumbersInTheFormsAMemberWritesThem() {
        assertThat(CvPiiMasker.mask("Phone: 0912345678")).isEqualTo("Phone: [PHONE_REDACTED]");
        assertThat(CvPiiMasker.mask("Phone: 091 234 5678")).isEqualTo("Phone: [PHONE_REDACTED]");
        assertThat(CvPiiMasker.mask("Phone: 0912.345.678")).isEqualTo("Phone: [PHONE_REDACTED]");
        assertThat(CvPiiMasker.mask("Phone: +84 912 345 678")).isEqualTo("Phone: [PHONE_REDACTED]");
        assertThat(CvPiiMasker.mask("Phone: (+84) 912345678")).isEqualTo("Phone: [PHONE_REDACTED]");
    }

    @Test
    void masksWebLinks() {
        assertThat(CvPiiMasker.mask("see https://github.com/an-dev/repo and www.an.dev, linkedin.com/in/an-nguyen."))
                .isEqualTo("see [LINK_REDACTED] and [LINK_REDACTED], [LINK_REDACTED].");
    }

    @Test
    void keepsTheNameAndTheDatesTheModelNeedsToRead() {
        String text = "Nguyen Van An\nSoftware Engineer at ABC Corp (2022 - 2025)\n2019 - 2022\n2015-2019\n"
                + "Improved latency by 50% over 1200000 requests";

        assertThat(CvPiiMasker.mask(text)).isEqualTo(text);
    }

    @Test
    void masksBothOfTwoAddressesWrittenDirectlyAfterEachOther() {
        assertThat(CvPiiMasker.mask("a@b.com_c@d.com")).isEqualTo("[EMAIL_REDACTED][EMAIL_REDACTED]");
    }

    @Test
    void readsALongRunWithoutAnAtSignInLinearTime() {
        String run = "a".repeat(100_000);

        assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> assertThat(CvPiiMasker.mask(run)).isEqualTo(run));
    }

    @Test
    void passesNullAndEmptyThrough() {
        assertThat(CvPiiMasker.mask(null)).isNull();
        assertThat(CvPiiMasker.mask("")).isEmpty();
    }
}
