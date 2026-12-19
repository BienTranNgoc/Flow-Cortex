package com.flowcortex.workflow.application;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Writes a tiny IPv4-only IP-to-country database in the MaxMind DB format (24-bit records) so tests need no
 * third-party data file. Each entry is a {@code /24} network of documentation or benchmark addresses.
 */
public final class MmdbFixture {

    /** The networks the committed fixture maps: TEST-NET-1 to VN, TEST-NET-2 to DE, TEST-NET-3 to KR, 198.18/24 to GB. */
    public static final Map<String, String> NETWORKS = Map.of(
            "192.0.2.0", "VN",
            "198.51.100.0", "DE",
            "203.0.113.0", "KR",
            "198.18.0.0", "GB");

    private static final byte[] METADATA_MARKER = {(byte) 0xAB, (byte) 0xCD, (byte) 0xEF,
            'M', 'a', 'x', 'M', 'i', 'n', 'd', '.', 'c', 'o', 'm'};

    private MmdbFixture() {
    }

    public static byte[] bytes() {
        return bytes(NETWORKS);
    }

    /** @param networks dotted {@code /24} base address to ISO country code */
    public static byte[] bytes(Map<String, String> networks) {
        List<int[]> nodes = new ArrayList<>();
        nodes.add(new int[] {-1, -1});
        Map<String, Integer> dataOffsets = new LinkedHashMap<>();
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        List<Object[]> leaves = new ArrayList<>();
        for (Map.Entry<String, String> network : new TreeMap<>(networks).entrySet()) {
            Integer offset = dataOffsets.get(network.getValue());
            if (offset == null) {
                offset = data.size();
                dataOffsets.put(network.getValue(), offset);
                writeCountry(data, network.getValue());
            }
            leaves.add(new Object[] {network.getKey(), offset});
        }
        for (Object[] leaf : leaves) {
            insert(nodes, prefixBits((String) leaf[0]), (Integer) leaf[1]);
        }
        int nodeCount = nodes.size();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int[] node : nodes) {
            for (int record : node) {
                int value = record == -1 ? nodeCount : record >= 0 ? record : nodeCount + 16 + (-record - 2);
                out.write(value >> 16);
                out.write(value >> 8);
                out.write(value);
            }
        }
        out.writeBytes(new byte[16]);
        out.writeBytes(data.toByteArray());
        out.writeBytes(METADATA_MARKER);
        writeMetadata(out, nodeCount);
        return out.toByteArray();
    }

    /** Records: {@code -1} empty, {@code >= 0} next node, {@code <= -2} data offset {@code -value - 2}. */
    private static void insert(List<int[]> nodes, boolean[] bits, int dataOffset) {
        int node = 0;
        for (int depth = 0; depth < bits.length; depth++) {
            int side = bits[depth] ? 1 : 0;
            if (depth == bits.length - 1) {
                nodes.get(node)[side] = -dataOffset - 2;
                return;
            }
            int next = nodes.get(node)[side];
            if (next < 0) {
                nodes.add(new int[] {-1, -1});
                next = nodes.size() - 1;
                nodes.get(node)[side] = next;
            }
            node = next;
        }
    }

    private static boolean[] prefixBits(String base) {
        String[] parts = base.split("\\.");
        boolean[] bits = new boolean[24];
        for (int octet = 0; octet < 3; octet++) {
            int value = Integer.parseInt(parts[octet]);
            for (int bit = 0; bit < 8; bit++) {
                bits[octet * 8 + bit] = (value >> (7 - bit) & 1) == 1;
            }
        }
        return bits;
    }

    private static void writeCountry(ByteArrayOutputStream out, String iso) {
        out.write(0xE1);
        string(out, "country");
        out.write(0xE1);
        string(out, "iso_code");
        string(out, iso);
    }

    private static void writeMetadata(ByteArrayOutputStream out, int nodeCount) {
        out.write(0xE9);
        string(out, "node_count");
        uint(out, 0xC0, nodeCount);
        string(out, "record_size");
        uint(out, 0xA0, 24);
        string(out, "ip_version");
        uint(out, 0xA0, 4);
        string(out, "database_type");
        string(out, "DBIP-Country-Lite");
        string(out, "languages");
        out.write(0x01);
        out.write(0x04);
        string(out, "en");
        string(out, "binary_format_major_version");
        uint(out, 0xA0, 2);
        string(out, "binary_format_minor_version");
        uint(out, 0xA0, 0);
        string(out, "build_epoch");
        out.write(0x04);
        out.write(0x02);
        out.writeBytes(new byte[] {0x65, 0x00, 0x00, 0x00});
        string(out, "description");
        out.write(0xE0);
    }

    private static void string(ByteArrayOutputStream out, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.write(0x40 | bytes.length);
        out.writeBytes(bytes);
    }

    private static void uint(ByteArrayOutputStream out, int typeBits, int value) {
        int size = value == 0 ? 0 : value < 0x100 ? 1 : value < 0x10000 ? 2 : value < 0x1000000 ? 3 : 4;
        out.write(typeBits | size);
        for (int shift = (size - 1) * 8; shift >= 0; shift -= 8) {
            out.write(value >> shift);
        }
    }
}
