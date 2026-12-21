package com.flowcortex.billing.momo;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.billing.provider.CallbackVerification;
import com.flowcortex.billing.provider.RefundQueryOutcome;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class MomoEdgeBranchesTest {

    private static final String ACCESS_KEY = "test_access_key_1234";
    private static final String SECRET_KEY = "test_secret_key_5678";
    private static final String ORDER_REF = "fc_0123456789abcdef0123456789abcdef";
    private static final String REQ_REF = UUID.randomUUID().toString();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-10T10:00:00Z"), ZoneOffset.UTC);
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static ObjectNode baseCallback() {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("partnerCode", "MOMO");
        node.put("orderId", ORDER_REF);
        node.put("requestId", REQ_REF);
        node.put("amount", 50_000L);
        node.put("orderInfo", "Pro");
        node.put("orderType", "momo_wallet");
        node.put("transId", 123456L);
        node.put("resultCode", 0);
        node.put("message", "OK");
        node.put("payType", "qr");
        node.put("responseTime", 1733824800000L);
        node.put("extraData", "");
        return node;
    }

    private static byte[] signed(ObjectNode payload) {
        ObjectNode signingView = payload.deepCopy();
        signingView.put("accessKey", ACCESS_KEY);
        String sig = MomoSigning.hmacHex(
                MomoSigning.signingString("ipn.oneTime", MomoSignedFields.IPN_ONE_TIME, signingView), SECRET_KEY);
        payload.put("signature", sig);
        return MAPPER.writeValueAsBytes(payload);
    }

    @Test
    void callbackVerifierCoversNullBlankOversizedNulAndFieldEdgeBranches() {
        assertThat(MomoCallbackVerifier.verify(null, ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);
        assertThat(MomoCallbackVerifier.verify(new byte[0], ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);
        assertThat(MomoCallbackVerifier.verify("[]".getBytes(StandardCharsets.UTF_8), ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);

        ObjectNode noSig = baseCallback();
        noSig.put("signature", 123);
        noSig.put("requestId", 123);
        assertThat(MomoCallbackVerifier.verify(MAPPER.writeValueAsBytes(noSig), ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);

        ObjectNode blankReq = baseCallback();
        blankReq.put("requestId", "   ");
        blankReq.put("signature", "");
        assertThat(MomoCallbackVerifier.verify(MAPPER.writeValueAsBytes(blankReq), ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);

        ObjectNode nulReq = baseCallback();
        nulReq.put("requestId", "abc\u0000def");
        assertThat(MomoCallbackVerifier.verify(MAPPER.writeValueAsBytes(nulReq), ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);

        ObjectNode longReq = baseCallback();
        longReq.put("requestId", "a".repeat(130));
        CallbackVerification.Rejected longRej = (CallbackVerification.Rejected) MomoCallbackVerifier.verify(
                MAPPER.writeValueAsBytes(longReq), ACCESS_KEY, SECRET_KEY, CLOCK);
        assertThat(longRej.requestId()).startsWith("sha256:");

        ObjectNode withNulKey = baseCallback();
        withNulKey.put("bad\u0000key", "x");
        assertThat(MomoCallbackVerifier.verify(signed(withNulKey), ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);

        ObjectNode withNulArray = baseCallback();
        withNulArray.putArray("tags").add("ok").add("bad\u0000val");
        assertThat(MomoCallbackVerifier.verify(signed(withNulArray), ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);

        ObjectNode withCleanArray = baseCallback();
        withCleanArray.putArray("tags").add("ok");
        withCleanArray.put("transId", 0);
        withCleanArray.put("message", "   ");
        withCleanArray.put("payType", "");
        CallbackVerification.Verified clean = (CallbackVerification.Verified) MomoCallbackVerifier.verify(
                signed(withCleanArray), ACCESS_KEY, SECRET_KEY, CLOCK);
        assertThat(clean.event().reference().providerTransactionId()).isNull();
        assertThat(clean.event().resultMessage()).isNull();
        assertThat(clean.event().providerPayType()).isNull();

        ObjectNode stringNumbers = baseCallback();
        stringNumbers.put("amount", "50000");
        stringNumbers.put("responseTime", "1733824800000");
        assertThat(MomoCallbackVerifier.verify(signed(stringNumbers), ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Verified.class);

        ObjectNode hugeStringAmount = baseCallback();
        hugeStringAmount.put("amount", "9999999999999999999");
        assertThat(MomoCallbackVerifier.verify(signed(hugeStringAmount), ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);

        ObjectNode hugeIntAmount = baseCallback();
        hugeIntAmount.put("amount", new java.math.BigInteger("99999999999999999999"));
        assertThat(MomoCallbackVerifier.verify(signed(hugeIntAmount), ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);

        ObjectNode badStringAmount = baseCallback();
        badStringAmount.put("amount", "abc");
        assertThat(MomoCallbackVerifier.verify(signed(badStringAmount), ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);

        ObjectNode negTime = baseCallback();
        negTime.put("responseTime", -1L);
        assertThat(MomoCallbackVerifier.verify(signed(negTime), ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);

        ObjectNode hugeTime = baseCallback();
        hugeTime.put("responseTime", 253_402_300_800_000L);
        assertThat(MomoCallbackVerifier.verify(signed(hugeTime), ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);

        ObjectNode boolTime = baseCallback();
        boolTime.put("responseTime", true);
        boolTime.put("signature", "dummy");
        assertThat(MomoCallbackVerifier.verify(MAPPER.writeValueAsBytes(boolTime), ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);

        ObjectNode badOrderRef = baseCallback();
        badOrderRef.put("orderId", "not_ours");
        assertThat(MomoCallbackVerifier.verify(signed(badOrderRef), ACCESS_KEY, SECRET_KEY, CLOCK))
                .isInstanceOf(CallbackVerification.Rejected.class);
    }

    @Test
    void signatureRejectionCoversAllParsingAndMaskingBranches() {
        assertThat(MomoSignatureRejection.describe("accessKey=123456789012&a=1", null)).isEmpty();
        assertThat(MomoSignatureRejection.describe("accessKey=123456789012&a=1", MAPPER.readTree("[]"))).isEmpty();
        assertThat(MomoSignatureRejection.describe("accessKey=123456789012&a=1",
                MAPPER.readTree("{\"resultCode\":true}"))).isEmpty();
        assertThat(MomoSignatureRejection.describe("accessKey=123456789012&a=1",
                MAPPER.readTree("{\"resultCode\":\"abc\"}"))).isEmpty();

        Optional<MomoSignatureRejection> noExpected = MomoSignatureRejection.describe("accessKey=short&bare&=x",
                MAPPER.readTree("{\"resultCode\":\"13\",\"message\":123,\"subErrors\":\"not-arr\"}"));
        assertThat(noExpected).isPresent();
        assertThat(noExpected.get().toLogLine("create")).contains("expected=none", "accessKey=***");

        JsonNode fallbackSubErrors = MAPPER.readTree("""
                {"resultCode":20,"message":"no key here","subErrors":[
                    123,
                    {"message":123},
                    {"field":123,"message":"not signing"},
                    {"field":"other","message":"accessKey=***&a=1&bare"},
                    {"field":"other2","message":"accessKey=***&a=2"}
                ]}
                """);
        Optional<MomoSignatureRejection> fromFallback = MomoSignatureRejection.describe(
                "accessKey=123456789012&a=1&bare&b=2", fallbackSubErrors);
        assertThat(fromFallback).isPresent();
        assertThat(fromFallback.get().firstDifferenceIndex()).isNotNull();
        assertThat(fromFallback.get().maskedFields()).containsExactly("accessKey");

        JsonNode prefixDiff = MAPPER.readTree("""
                {"errorCode":11007,"message":"Bad sig: accessKey=123456789012&a=1."}
                """);
        Optional<MomoSignatureRejection> shorter = MomoSignatureRejection.describe(
                "accessKey=123456789012&a=1&b=2", prefixDiff);
        assertThat(shorter).isPresent();
        assertThat(shorter.get().firstDifferenceIndex()).isEqualTo("accessKey=123456789012&a=1".length());

        JsonNode messageNoAmp = MAPPER.readTree("{\"resultCode\":13,\"message\":\"accessKey=onlyone\"}");
        assertThat(MomoSignatureRejection.describe("accessKey=123456789012&a=1", messageNoAmp).get().expected())
                .isNull();
    }

    @Test
    void refundQueryCoversAllEdgeBranches() {
        assertThat(MomoRefundQuery.interpret(null, ORDER_REF)).isInstanceOf(RefundQueryOutcome.Unknown.class);
        assertThat(MomoRefundQuery.interpret(MAPPER.readTree("[]"), ORDER_REF))
                .isInstanceOf(RefundQueryOutcome.Unknown.class);
        assertThat(MomoRefundQuery.interpret(MAPPER.readTree("{\"resultCode\":0,\"refundTrans\":123}"), ORDER_REF))
                .isInstanceOf(RefundQueryOutcome.Unknown.class);
        assertThat(MomoRefundQuery.interpret(MAPPER.readTree("{\"resultCode\":0,\"refundTrans\":[123]}"), ORDER_REF))
                .isInstanceOf(RefundQueryOutcome.Unknown.class);
        assertThat(MomoRefundQuery.interpret(MAPPER.readTree("""
                {"resultCode":0,"refundTrans":[{"orderId":"other","resultCode":0,"transId":1,"amount":100}]}
                """), ORDER_REF)).isInstanceOf(RefundQueryOutcome.Unknown.class);
        assertThat(MomoRefundQuery.interpret(MAPPER.readTree("""
                {"resultCode":0,"refundTrans":[{"resultCode":0,"transId":"","amount":100}]}
                """), ORDER_REF)).isInstanceOf(RefundQueryOutcome.Unknown.class);
        assertThat(MomoRefundQuery.interpret(MAPPER.readTree("""
                {"resultCode":0,"refundTrans":[{"resultCode":0,"transId":true,"amount":"100"}]}
                """), ORDER_REF)).isInstanceOf(RefundQueryOutcome.Unknown.class);
        assertThat(MomoRefundQuery.interpret(MAPPER.readTree("""
                {"resultCode":0,"refundTrans":[{"resultCode":0,"transId":"9","amount":-1}]}
                """), ORDER_REF)).isInstanceOf(RefundQueryOutcome.Unknown.class);
        assertThat(MomoRefundQuery.interpret(MAPPER.readTree("""
                {"resultCode":0,"refundTrans":[{"resultCode":0,"transId":"9","amount":99999999999999999999}]}
                """), ORDER_REF)).isInstanceOf(RefundQueryOutcome.Unknown.class);
        assertThat(MomoRefundQuery.interpret(MAPPER.readTree("""
                {"resultCode":0,"refundTrans":[{"resultCode":1080}]}
                """), ORDER_REF)).isInstanceOf(RefundQueryOutcome.StillPending.class);
    }
}
