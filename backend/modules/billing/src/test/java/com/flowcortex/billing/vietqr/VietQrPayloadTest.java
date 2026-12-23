package com.flowcortex.billing.vietqr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class VietQrPayloadTest {

    /** The vendor's published vector and three recomputed ones; the last is a static code with no amount. */
    static Stream<Arguments> vectors() {
        return Stream.of(
                arguments("970415", "113366668888", 79_000L, "Ung Ho Quy Vac Xin",
                        "00020101021238560010A000000727012600069704150112113366668888"
                                + "0208QRIBFTTA53037045405790005802VN62220818Ung Ho Quy Vac Xin63043ACF"),
                arguments("970436", "1017595600", 180_000L, "thanh toan don hang",
                        "00020101021238540010A000000727012400069704360110101759560002"
                                + "08QRIBFTTA530370454061800005802VN62230819thanh toan don hang630470FA"),
                arguments("970423", "mynamebvh", 50_000L, "test",
                        "00020101021238530010A000000727012300069704230109mynamebvh0208QRIBFTTA"
                                + "53037045405500005802VN62080804test6304AB76"),
                arguments("970407", "9602091996", null, null,
                        "00020101021138540010A00000072701240006970407011096020919960208QRIBFTTA"
                                + "53037045802VN630434A0"));
    }

    @ParameterizedTest
    @MethodSource("vectors")
    void thePayloadEqualsTheVector(String bin, String account, Long amount, String content, String expected) {
        assertThat(VietQrPayload.build(bin, account, amount, content)).isEqualTo(expected);
    }

    @Test
    void theChecksumIsCcittFalse() {
        assertThat(VietQrPayload.crc("123456789")).isEqualTo("29B1");
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "970415,113366668888,79000,abcdefghijklmnopqrstuvwxyz",
            "970415,113366668888,79000,Ủng hộ",
            "970415,113366668888,79000,''",
            "970415,12345678901234567890,79000,a",
            "970415,11 33,79000,a",
            "97041,113366668888,79000,a",
            "970415,113366668888,0,a",
            "970415,113366668888,-1,a",
            "970415,113366668888,10000000000000,a"
    })
    void contentThatIsTooLongOrNotAsciiIsRefused(String bin, String account, Long amount, String content) {
        assertThatThrownBy(() -> VietQrPayload.build(bin, account, amount, content))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
