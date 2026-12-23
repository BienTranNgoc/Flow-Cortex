package com.flowcortex.billing.vietqr;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** The NAPAS account-transfer payload in the EMVCo merchant-presented layout: tag, two-digit length, value. */
final class VietQrPayload {

    private static final String NAPAS_GUID = "A000000727";
    private static final String TO_ACCOUNT = "QRIBFTTA";
    private static final long AMOUNT_MAX = 9_999_999_999_999L;

    private static final Pattern BIN = Pattern.compile("[0-9]{6}");
    private static final Pattern ACCOUNT = Pattern.compile("[0-9A-Za-z]{1,19}");
    // EMVCo purpose of transaction (62-08): at most 25 characters, printable ASCII here.
    private static final Pattern CONTENT = Pattern.compile("[\\x20-\\x7E]{1,25}");

    private VietQrPayload() {
    }

    /**
     * A null amount makes a static code the payer types the amount into; a null content leaves it out.
     *
     * @throws IllegalArgumentException when a value does not fit the format
     */
    static String build(String bankBin, String account, Long amountVnd, String content) {
        require(BIN.matcher(bankBin).matches(), "bank");
        require(ACCOUNT.matcher(account).matches(), "account");
        require(amountVnd == null || amountVnd > 0 && amountVnd <= AMOUNT_MAX, "amount");
        require(content == null || CONTENT.matcher(content).matches(), "content");

        String beneficiary = field("00", bankBin) + field("01", account);
        StringBuilder payload = new StringBuilder()
                .append(field("00", "01"))
                .append(field("01", amountVnd == null ? "11" : "12"))
                .append(field("38", field("00", NAPAS_GUID) + field("01", beneficiary) + field("02", TO_ACCOUNT)))
                .append(field("53", "704"));
        if (amountVnd != null) {
            payload.append(field("54", Long.toString(amountVnd)));
        }
        payload.append(field("58", "VN"));
        if (content != null) {
            payload.append(field("62", field("08", content)));
        }
        payload.append("6304");
        return payload.append(crc(payload.toString())).toString();
    }

    /** CRC-16/CCITT-FALSE as four uppercase hex digits. */
    static String crc(String text) {
        int crc = 0xFFFF;
        for (byte b : text.getBytes(StandardCharsets.US_ASCII)) {
            crc ^= (b & 0xFF) << 8;
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc & 0x8000) != 0 ? (crc << 1) ^ 0x1021 : crc << 1;
            }
        }
        return String.format("%04X", crc & 0xFFFF);
    }

    private static String field(String tag, String value) {
        return tag + String.format("%02d", value.length()) + value;
    }

    private static void require(boolean accepted, String field) {
        if (!accepted) {
            throw new IllegalArgumentException("Not a VietQR " + field);
        }
    }
}
