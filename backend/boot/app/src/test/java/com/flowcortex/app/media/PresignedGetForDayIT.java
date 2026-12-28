package com.flowcortex.app.media;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.media.api.AssetFileLink;
import com.flowcortex.media.api.AssetFiles;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/** The object store accepts a link signed for the day, both for a whole read and for the part a player asks for. */
@Testcontainers
@SpringBootTest
class PresignedGetForDayIT extends AbstractPostgresBootTest {

    private static final String KEY = "films/Đèn lồng của Na/cảnh 1 (bản cuối)+.mp4";

    @Autowired
    private AssetFiles files;

    @Test
    void aLinkForTheDayReadsTheFileWholeAndInPart() throws Exception {
        try (S3Client root = objectStore()) {
            root.putObject(o -> o.bucket(MEDIA_BUCKET).key(KEY).contentType("video/mp4"),
                    RequestBody.fromString("0123456789"));
        }
        AssetFileLink link = files.signForDay(MEDIA_BUCKET, KEY, AssetFiles.Disposition.INLINE,
                "Đèn lồng của Na.mp4", "video/mp4");
        try (HttpClient client = HttpClient.newHttpClient()) {
            URI address = URI.create(link.url());

            HttpResponse<String> whole = client.send(HttpRequest.newBuilder(address).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(whole.statusCode()).isEqualTo(200);
            assertThat(whole.body()).isEqualTo("0123456789");
            assertThat(whole.headers().firstValue("Content-Disposition"))
                    .hasValueSatisfying(header -> assertThat(header).startsWith("inline; filename=\"Den long"));

            HttpResponse<String> part = client.send(
                    HttpRequest.newBuilder(address).header("Range", "bytes=2-5").GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(part.statusCode()).isEqualTo(206);
            assertThat(part.body()).isEqualTo("2345");
        }
    }
}
