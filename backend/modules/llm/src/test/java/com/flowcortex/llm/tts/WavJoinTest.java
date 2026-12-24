package com.flowcortex.llm.tts;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class WavJoinTest {

    private static byte[] wav(int format, int channels, int rate, int bits, byte[] samples, boolean extraOddChunk) {
        int extra = extraOddChunk ? 12 : 0;
        int dataChunk = 8 + samples.length + (samples.length & 1);
        ByteBuffer buf = ByteBuffer.allocate(12 + extra + 24 + dataChunk).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(buf.capacity() - 8)
                .put("WAVE".getBytes(StandardCharsets.US_ASCII));
        if (extraOddChunk) {
            buf.put("JUNK".getBytes(StandardCharsets.US_ASCII)).putInt(3).put(new byte[]{1, 2, 3, 0});
        }
        buf.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16)
                .putShort((short) format).putShort((short) channels).putInt(rate)
                .putInt(rate * channels * bits / 8).putShort((short) (channels * bits / 8)).putShort((short) bits);
        buf.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(samples.length).put(samples);
        if ((samples.length & 1) == 1) {
            buf.put((byte) 0);
        }
        return buf.array();
    }

    @Test
    void joinsValidWavsAndRejectsMalformedOrMismatchedInputs() {
        assertThat(WavJoin.join(List.of())).isNull();
        assertThat(WavJoin.join(List.of(new byte[4]))).isNull();
        assertThat(WavJoin.join(List.of("BAD!1234WAVE".getBytes(StandardCharsets.US_ASCII)))).isNull();
        assertThat(WavJoin.join(List.of("RIFF1234BAD!".getBytes(StandardCharsets.US_ASCII)))).isNull();

        byte[] negativeSize = wav(1, 1, 16000, 16, new byte[]{1, 2}, false);
        ByteBuffer.wrap(negativeSize).order(ByteOrder.LITTLE_ENDIAN).putInt(16, -1);
        assertThat(WavJoin.join(List.of(negativeSize))).isNull();

        byte[] truncatedChunk = wav(1, 1, 16000, 16, new byte[]{1, 2}, false);
        ByteBuffer.wrap(truncatedChunk).order(ByteOrder.LITTLE_ENDIAN).putInt(40, 999);
        assertThat(WavJoin.join(List.of(truncatedChunk))).isNull();

        ByteBuffer dataBeforeFmt = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        dataBeforeFmt.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(16)
                .put("WAVEdata".getBytes(StandardCharsets.US_ASCII)).putInt(4).putInt(0);
        assertThat(WavJoin.join(List.of(dataBeforeFmt.array()))).isNull();

        ByteBuffer noData = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN);
        noData.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(28)
                .put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16)
                .putShort((short) 1).putShort((short) 1).putInt(16000).putInt(32000)
                .putShort((short) 2).putShort((short) 16);
        assertThat(WavJoin.join(List.of(noData.array()))).isNull();

        byte[] base = wav(1, 1, 16000, 16, new byte[]{1, 2, 3, 4}, true);
        assertThat(WavJoin.join(List.of(base, wav(2, 1, 16000, 16, new byte[]{5, 6}, false)))).isNull();
        assertThat(WavJoin.join(List.of(base, wav(1, 2, 16000, 16, new byte[]{5, 6}, false)))).isNull();
        assertThat(WavJoin.join(List.of(base, wav(1, 1, 8000, 16, new byte[]{5, 6}, false)))).isNull();
        assertThat(WavJoin.join(List.of(base, wav(1, 1, 16000, 8, new byte[]{5, 6}, false)))).isNull();

        byte[] joined = WavJoin.join(List.of(base, wav(1, 1, 16000, 16, new byte[]{5, 6}, false)));
        assertThat(joined).isNotNull().hasSize(44 + 6);
    }
}
