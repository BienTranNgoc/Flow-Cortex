package com.flowcortex.llm.tts;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Joins RIFF WAV files of one PCM format into a single WAV, the way the TTS port stitches the parts of long text. */
final class WavJoin {

    private static final int HEADER_BYTES = 44;

    private static final int MAX_DATA_BYTES = Integer.MAX_VALUE - HEADER_BYTES;

    private record Pcm(int format, int channels, int rate, int bits, byte[] data) {

        boolean sameFormat(Pcm other) {
            return format == other.format && channels == other.channels && rate == other.rate
                    && bits == other.bits;
        }
    }

    private WavJoin() {
    }

    /** One WAV holding every part's samples in order, or {@code null} when a part is no WAV or its format differs. */
    static byte[] join(List<byte[]> wavs) {
        Pcm first = null;
        long total = 0;
        List<Pcm> parsed = new ArrayList<>(wavs.size());
        for (byte[] wav : wavs) {
            Pcm pcm = parse(wav);
            if (pcm == null || (first != null && !first.sameFormat(pcm))) {
                return null;
            }
            first = first == null ? pcm : first;
            total += pcm.data().length;
            parsed.add(pcm);
        }
        if (first == null || total > MAX_DATA_BYTES) {
            return null;
        }
        int dataBytes = (int) total;
        ByteBuffer out = ByteBuffer.allocate(HEADER_BYTES + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        out.put(ascii("RIFF")).putInt(36 + dataBytes).put(ascii("WAVEfmt ")).putInt(16)
                .putShort((short) first.format()).putShort((short) first.channels()).putInt(first.rate())
                .putInt(first.rate() * first.channels() * first.bits() / 8)
                .putShort((short) (first.channels() * first.bits() / 8)).putShort((short) first.bits())
                .put(ascii("data")).putInt(dataBytes);
        parsed.forEach(pcm -> out.put(pcm.data()));
        return out.array();
    }

    /** The format and sample bytes of a WAV; {@code null} when its chunks are missing or run past the end. */
    private static Pcm parse(byte[] wav) {
        if (wav.length < 12 || !"RIFF".equals(tag(wav, 0)) || !"WAVE".equals(tag(wav, 8))) {
            return null;
        }
        ByteBuffer in = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        int format = -1;
        int channels = 0;
        int rate = 0;
        int bits = 0;
        int offset = 12;
        while (offset + 8 <= wav.length) {
            String id = tag(wav, offset);
            int size = in.getInt(offset + 4);
            int body = offset + 8;
            if (size < 0 || body + (long) size > wav.length) {
                return null;
            }
            if ("fmt ".equals(id) && size >= 16) {
                format = in.getShort(body) & 0xFFFF;
                channels = in.getShort(body + 2) & 0xFFFF;
                rate = in.getInt(body + 4);
                bits = in.getShort(body + 14) & 0xFFFF;
            } else if ("data".equals(id)) {
                if (format < 0) {
                    return null;
                }
                byte[] data = new byte[size];
                System.arraycopy(wav, body, data, 0, size);
                return new Pcm(format, channels, rate, bits, data);
            }
            offset = body + size + (size & 1);
        }
        return null;
    }

    private static String tag(byte[] wav, int offset) {
        return new String(wav, offset, 4, StandardCharsets.US_ASCII);
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
