package com.flowcortex.user.apicall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class CachedBodyRequestTest {

    @Test
    void replaysCachedBytesViaInputStreamAndContentLength() throws IOException {
        byte[] bytes = "hello".getBytes(StandardCharsets.UTF_8);
        CachedBodyRequest wrapped = new CachedBodyRequest(new MockHttpServletRequest(), bytes);

        assertThat(wrapped.getContentLength()).isEqualTo(5);
        assertThat(wrapped.getContentLengthLong()).isEqualTo(5L);

        ServletInputStream stream = wrapped.getInputStream();
        assertThat(stream.isReady()).isTrue();
        assertThat(stream.isFinished()).isFalse();
        assertThat(stream.read()).isEqualTo('h');
        byte[] rest = new byte[4];
        assertThat(stream.read(rest, 0, 4)).isEqualTo(4);
        assertThat(new String(rest, StandardCharsets.UTF_8)).isEqualTo("ello");
        assertThat(stream.isFinished()).isTrue();
        assertThatThrownBy(() -> stream.setReadListener(new ReadListener() {
            @Override
            public void onDataAvailable() {}

            @Override
            public void onAllDataRead() {}

            @Override
            public void onError(Throwable t) {}
        })).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void getReaderUsesUtf8ByDefaultAndHonorsCharacterEncoding() throws IOException {
        MockHttpServletRequest base = new MockHttpServletRequest();
        byte[] utf8 = "café".getBytes(StandardCharsets.UTF_8);
        try (BufferedReader reader = new CachedBodyRequest(base, utf8).getReader()) {
            assertThat(reader.readLine()).isEqualTo("café");
        }

        base.setCharacterEncoding("ISO-8859-1");
        byte[] latin1 = "café".getBytes(StandardCharsets.ISO_8859_1);
        try (BufferedReader reader = new CachedBodyRequest(base, latin1).getReader()) {
            assertThat(reader.readLine()).isEqualTo("café");
        }
    }
}
