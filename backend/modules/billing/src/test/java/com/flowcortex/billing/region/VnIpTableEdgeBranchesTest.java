package com.flowcortex.billing.region;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.billing.region.VnIpTable.Source;
import com.flowcortex.billing.region.VnIpTable.V4Record;
import com.flowcortex.billing.region.VnIpTable.V6Record;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class VnIpTableEdgeBranchesTest {

    private static final Instant GEN = Instant.parse("2026-12-01T00:00:00Z");

    @Test
    void vnIpTableMergesV6SearchesRangesSerialisesAndToString() {
        BigInteger v6a = IpAddress.parseIpv6("2402:800::");
        BigInteger v6b = IpAddress.parseIpv6("2402:801::");
        BigInteger v6c = IpAddress.parseIpv6("2405:4800::");
        VnIpTable table = VnIpTable.build(
                List.of(new V4Record(IpAddress.parseIpv4("14.160.0.0"), 256)),
                List.of(new V6Record(v6a, 32), new V6Record(v6b, 32), new V6Record(v6c, 32)),
                GEN,
                List.of(new Source("apnic", "https://example.test/apnic", "1", "20261201", null)));

        assertThat(table.ipv4RangeCount()).isEqualTo(1);
        assertThat(table.ipv6RangeCount()).isEqualTo(2);
        assertThat(table.toString()).contains("ipv4Ranges=1", "ipv6Ranges=2", "apnic");
        assertThat(VnIpTable.verdict("2400::1", table)).isEqualTo(RegionVerdict.FOREIGN);
        assertThat(VnIpTable.verdict("2402:800::1", table)).isEqualTo(RegionVerdict.VN);
        assertThat(VnIpTable.verdict("2405:4800::1", table)).isEqualTo(RegionVerdict.VN);
        assertThat(VnIpTable.verdict("2406::1", table)).isEqualTo(RegionVerdict.FOREIGN);

        String serialised = table.serialise();
        VnIpTable roundTripped = VnIpTable.deserialise(serialised);
        assertThat(roundTripped.ipv6RangeCount()).isEqualTo(2);
    }

    @Test
    void vnIpTableDeserialiseRejectsAllMalformedShapes() {
        String h = "{\"generatedAt\":\"2026-12-01T00:00:00Z\",\"sources\":[]";
        String c = h + ",\"ipv4RecordCount\":0,\"ipv6RecordCount\":0";
        List<String> invalid = List.of(
                "not json",
                "null",
                "[]",
                "{}",
                "{\"generatedAt\":123}",
                "{\"generatedAt\":\"not-a-date\"}",
                "{\"generatedAt\":\"2026-12-01T00:00:00Z\",\"sources\":{}}",
                "{\"generatedAt\":\"2026-12-01T00:00:00Z\",\"sources\":[\"bad\"]}",
                "{\"generatedAt\":\"2026-12-01T00:00:00Z\",\"sources\":[{\"registry\":1,\"url\":\"u\"}]}",
                "{\"generatedAt\":\"2026-12-01T00:00:00Z\",\"sources\":[{\"registry\":\"a\",\"url\":1}]}",
                "{\"generatedAt\":\"2026-12-01T00:00:00Z\",\"sources\":[{\"registry\":\"a\",\"url\":\"u\",\"serial\":1}]}",
                h + ",\"ipv4RecordCount\":\"1\"}",
                h + ",\"ipv4RecordCount\":999999999999}",
                h + ",\"ipv4RecordCount\":-1}",
                c + ",\"ipv4\":{}}",
                c + ",\"ipv4\":[1]}",
                c + ",\"ipv4\":[[\"1.1.1.1\"]]}",
                c + ",\"ipv4\":[[1,\"1.1.1.1\"]]}",
                c + ",\"ipv4\":[[\"1.1.1.1\",2]]}",
                c + ",\"ipv4\":[[\"bad\",\"1.1.1.1\"]]}",
                c + ",\"ipv4\":[[\"1.1.1.1\",\"bad\"]]}",
                c + ",\"ipv4\":[[\"2.2.2.2\",\"1.1.1.1\"]]}",
                c + ",\"ipv4\":[],\"ipv6\":[[\"bad\",\"::1\"]]}",
                c + ",\"ipv4\":[],\"ipv6\":[[\"::1\",\"bad\"]]}",
                c + ",\"ipv4\":[],\"ipv6\":[[\"::2\",\"::1\"]]}"
        );
        for (String json : invalid) {
            assertThatThrownBy(() -> VnIpTable.deserialise(json)).isInstanceOf(IllegalArgumentException.class);
        }

        String nullableSource = """
                {"generatedAt":"2026-12-01T00:00:00Z",
                 "sources":[{"registry":"apnic","url":"https://x","serial":null}],
                 "ipv4RecordCount":0,"ipv6RecordCount":0,"ipv4":[],"ipv6":[]}
                """;
        assertThat(VnIpTable.deserialise(nullableSource).sources()).hasSize(1);
    }

    @Test
    void ipAddressEdgeBranches() {
        assertThat(IpAddress.parseIpv4(null)).isEqualTo(-1);
        assertThat(IpAddress.parseIpv4("1.2.3.4000")).isEqualTo(-1);
        assertThat(IpAddress.parseIpv4("1.2.3.a")).isEqualTo(-1);
        assertThat(IpAddress.parseIpv4("1.2.3./")).isEqualTo(-1);
        assertThat(IpAddress.parseIpv4("1.2.3.:")).isEqualTo(-1);
        assertThat(IpAddress.parseIpv6(null)).isNull();
        assertThat(IpAddress.parseIpv6("")).isNull();
        assertThat(IpAddress.parseIpv6("1.2.3.4")).isNull();
        assertThat(IpAddress.parseIpv6("1:2::3::4")).isNull();
        assertThat(IpAddress.parseIpv6("1:2:3:4:5:6:7:8:9")).isNull();
        assertThat(IpAddress.parseIpv6("1:2:3:4:5:6:7::8")).isNull();
        assertThat(IpAddress.parseIpv6("1.2.3.4::1")).isNull();
        assertThat(IpAddress.parseIpv6("::1.2.3.4:5")).isNull();
        assertThat(IpAddress.parseIpv6("::999.1.1.1")).isNull();
        assertThat(IpAddress.parseIpv6("1::12345")).isNull();
        assertThat(IpAddress.parseIpv6("1::g")).isNull();
        assertThat(IpAddress.parseIpv6("1::\u0661")).isNull();
        assertThat(IpAddress.parse("2001:db8::1").orElseThrow().isNonPublic()).isTrue();
        assertThat(IpAddress.parse("2001:db9::1").orElseThrow().isNonPublic()).isFalse();
        assertThat(IpAddress.parse("4000::1").orElseThrow().isNonPublic()).isTrue();
    }
}
