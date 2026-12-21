package com.flowcortex.llm.ark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ArkFilesTest {

    private static final String KEY = "test-only-ark-key";
    private static final String FILES = "https://ark.test/api/v3/files";
    private static final String FILE = FILES + "/file-1";
    private static final String MODEL = "seed-2-0-mini-260428";
    private static final String UPLOADED = "{\"id\":\"file-1\",\"status\":\"processing\"}";
    private static final String PROCESSING = "{\"id\":\"file-1\",\"status\":\"processing\"}";
    private static final String ACTIVE = "{\"id\":\"file-1\",\"status\":\"active\"}";
    private static final String FAILED = "{\"id\":\"file-1\",\"status\":\"failed\"}";
    private static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");
    private static final Instant EXPIRY = NOW.plusSeconds(86_700);
    private static final Supplier<Optional<Duration>> NO_DEADLINE = Optional::empty;

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final List<Duration> clientTimeouts = new ArrayList<>();
    private final List<Duration> sleeps = new ArrayList<>();
    private final ArkFileLedger ledger = mock(ArkFileLedger.class);
    private final AtomicReference<ArkFiles.Sleeper> sleeper = new AtomicReference<>(sleeps::add);

    private final ArkFiles files = new ArkFiles(
            new ArkProperties(KEY, "https://ark.test/api/v3", List.of()),
            timeout -> {
                clientTimeouts.add(timeout);
                return builder.build();
            },
            ledger,
            wait -> sleeper.get().sleep(wait),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @AfterEach
    void clearTheInterruptFlag() {
        Thread.interrupted();
    }

    private static Supplier<Optional<Duration>> left(Duration left) {
        return () -> Optional.of(left);
    }

    private static byte[] video() {
        return "VIDEO-BYTES".getBytes(StandardCharsets.UTF_8);
    }

    private void uploadAnswers() {
        server.expect(requestTo(FILES)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer " + KEY))
                .andRespond(withSuccess(UPLOADED, MediaType.APPLICATION_JSON));
    }

    private void pollAnswers(String body) {
        server.expect(requestTo(FILE)).andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer " + KEY))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
    }

    private void deleteAnswers(HttpStatus status) {
        server.expect(requestTo(FILE)).andExpect(method(HttpMethod.DELETE))
                .andExpect(header("Authorization", "Bearer " + KEY)).andRespond(withStatus(status));
    }

    private static String field(String multipart, String name) {
        Matcher matcher = Pattern.compile("name=\"" + Pattern.quote(name) + "\"[^\\r\\n]*\\r\\n(?:[^\\r\\n]+\\r\\n)*\\r\\n"
                + "(.*?)\\r\\n--", Pattern.DOTALL).matcher(multipart);
        assertThat(matcher.find()).as("form field " + name).isTrue();
        return matcher.group(1);
    }

    @Test
    void uploadSendsTheFormFieldsAndPollsUntilActive() {
        AtomicReference<String> form = new AtomicReference<>();
        server.expect(requestTo(FILES)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer " + KEY))
                .andExpect(content().contentTypeCompatibleWith(MediaType.MULTIPART_FORM_DATA))
                .andExpect(request -> form.set(((MockClientHttpRequest) request).getBodyAsString()))
                .andRespond(withSuccess(UPLOADED, MediaType.APPLICATION_JSON));
        pollAnswers(PROCESSING);
        pollAnswers(ACTIVE);

        String fileId = files.uploadAndWait(video(), "video/mp4", MODEL, 0.5, NO_DEADLINE);

        assertThat(fileId).isEqualTo("file-1");
        assertThat(field(form.get(), "purpose")).isEqualTo("user_data");
        assertThat(field(form.get(), "preprocess_configs[video][model]")).isEqualTo(MODEL);
        assertThat(field(form.get(), "preprocess_configs[video][fps]")).isEqualTo("0.5");
        assertThat(field(form.get(), "expire_at")).isEqualTo(String.valueOf(EXPIRY.getEpochSecond()));
        assertThat(form.get()).contains("name=\"file\"").contains("VIDEO-BYTES").contains("video/mp4");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(3));
        assertThat(clientTimeouts).containsExactly(Duration.ofSeconds(300), Duration.ofSeconds(30),
                Duration.ofSeconds(30));
        server.verify();
        verifyNoInteractions(ledger);
    }

    @Test
    void aFailedUploadFailsUpstreamWithoutADelete() {
        server.expect(requestTo(FILES)).andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, NO_DEADLINE))
                .isInstanceOf(ArkFileFailure.class);

        server.verify();
        verifyNoInteractions(ledger);
    }

    @Test
    void aFailedFileIsDeletedAndFailsUpstream() {
        uploadAnswers();
        pollAnswers(FAILED);
        deleteAnswers(HttpStatus.OK);

        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, NO_DEADLINE))
                .isInstanceOf(ArkFileFailure.class);

        server.verify();
        verifyNoInteractions(ledger);
    }

    @Test
    void aFileNeverActiveAfterSixtyPollsIsDeletedAndFailsUpstream() {
        uploadAnswers();
        server.expect(times(60), requestTo(FILE)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(PROCESSING, MediaType.APPLICATION_JSON));
        deleteAnswers(HttpStatus.OK);

        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, NO_DEADLINE))
                .isInstanceOf(ArkFileFailure.class);

        server.verify();
        assertThat(sleeps).hasSize(59).containsOnly(Duration.ofSeconds(3));
        verifyNoInteractions(ledger);
    }

    @Test
    void aDelete404CountsAsDeleted() {
        deleteAnswers(HttpStatus.NOT_FOUND);

        files.deleteOrRecord("file-1", EXPIRY, NO_DEADLINE);

        server.verify();
        verifyNoInteractions(ledger);
    }

    @Test
    void aFailedDeleteIsRecordedInTheLedger() {
        deleteAnswers(HttpStatus.SERVICE_UNAVAILABLE);

        files.deleteOrRecord("file-1", EXPIRY, NO_DEADLINE);

        verify(ledger).record("file-1", EXPIRY);
    }

    @Test
    void aTimeoutAServerErrorAndTooManyRequestsMakeADeleteUnavailable() {
        server.expect(requestTo(FILE)).andExpect(method(HttpMethod.DELETE))
                .andRespond(withException(new SocketTimeoutException("read timed out")));
        deleteAnswers(HttpStatus.BAD_GATEWAY);
        deleteAnswers(HttpStatus.TOO_MANY_REQUESTS);
        deleteAnswers(HttpStatus.BAD_REQUEST);
        deleteAnswers(HttpStatus.OK);

        assertThat(files.delete("file-1", Duration.ofSeconds(30))).isEqualTo(ArkFiles.Delete.UNAVAILABLE);
        assertThat(files.delete("file-1", Duration.ofSeconds(30))).isEqualTo(ArkFiles.Delete.UNAVAILABLE);
        assertThat(files.delete("file-1", Duration.ofSeconds(30))).isEqualTo(ArkFiles.Delete.UNAVAILABLE);
        assertThat(files.delete("file-1", Duration.ofSeconds(30))).isEqualTo(ArkFiles.Delete.REJECTED);
        assertThat(files.delete("file-1", Duration.ofSeconds(7))).isEqualTo(ArkFiles.Delete.DELETED);

        assertThat(clientTimeouts).last().isEqualTo(Duration.ofSeconds(7));
        verifyNoInteractions(ledger);
    }

    @Test
    void aDeleteThatCannotConnectIsRecordedInTheLedger() {
        server.expect(requestTo(FILE)).andExpect(method(HttpMethod.DELETE))
                .andRespond(withException(new IOException("connection reset")));

        files.deleteOrRecord("file-1", EXPIRY, NO_DEADLINE);

        verify(ledger).record("file-1", EXPIRY);
    }

    @Test
    void anInterruptBetweenPollsRecordsTheFileWithoutADeleteAndKeepsTheFlag() {
        uploadAnswers();
        pollAnswers(PROCESSING);
        sleeper.set(wait -> {
            throw new InterruptedException();
        });

        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, NO_DEADLINE))
                .isInstanceOf(IllegalStateException.class);

        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        server.verify();
        verify(ledger).record("file-1", EXPIRY);
    }

    @Test
    void anInterruptDuringAPollRecordsTheFileWithoutADelete() {
        uploadAnswers();
        server.expect(requestTo(FILE)).andExpect(method(HttpMethod.GET)).andRespond(request -> {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        });

        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, NO_DEADLINE))
                .isInstanceOf(IllegalStateException.class);

        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        server.verify();
        verify(ledger).record("file-1", EXPIRY);
    }

    @Test
    void noUploadStartsWithUnderOneSecondLeft() {
        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, left(Duration.ofMillis(900))))
                .isInstanceOf(ArkFileDeadline.class);

        server.verify();
        assertThat(clientTimeouts).isEmpty();
        verifyNoInteractions(ledger);
    }

    @Test
    void theUploadTimeoutIsCutToTheTimeLeft() {
        uploadAnswers();
        pollAnswers(ACTIVE);

        files.uploadAndWait(video(), "video/mp4", MODEL, 1, left(Duration.ofSeconds(8)));

        assertThat(clientTimeouts).containsExactly(Duration.ofSeconds(8), Duration.ofSeconds(8));
    }

    @Test
    void anUploadThatTimesOutUnderACutIsADeadlineNotAFailure() {
        server.expect(requestTo(FILES)).andExpect(method(HttpMethod.POST))
                .andRespond(withException(new SocketTimeoutException("read timed out")));

        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, left(Duration.ofSeconds(8))))
                .isInstanceOf(ArkFileDeadline.class);

        verifyNoInteractions(ledger);
    }

    @Test
    void aPollWaitLongerThanTheTimeLeftEndsTimeoutAndRecordsTheFile() {
        uploadAnswers();
        pollAnswers(PROCESSING);

        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, left(Duration.ofSeconds(2))))
                .isInstanceOf(ArkFileDeadline.class);

        server.verify();
        assertThat(sleeps).isEmpty();
        verify(ledger).record("file-1", EXPIRY);
    }

    @Test
    void aPollCutByTheDeadlineEndsTimeoutAndRecordsTheFile() {
        uploadAnswers();
        server.expect(requestTo(FILE)).andExpect(method(HttpMethod.GET))
                .andRespond(withException(new SocketTimeoutException("read timed out")));

        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, left(Duration.ofSeconds(8))))
                .isInstanceOf(ArkFileDeadline.class);

        server.verify();
        verify(ledger).record("file-1", EXPIRY);
    }

    @Test
    void aDeleteUnderADeadlineIsBoundedByTheTimeLeftAndRecordsUnderOneSecond() {
        deleteAnswers(HttpStatus.OK);

        files.deleteOrRecord("file-1", EXPIRY, left(Duration.ofSeconds(5)));

        server.verify();
        assertThat(clientTimeouts).containsExactly(Duration.ofSeconds(5));
        verifyNoInteractions(ledger);

        files.deleteOrRecord("file-1", EXPIRY, left(Duration.ofMillis(900)));

        assertThat(clientTimeouts).hasSize(1);
        verify(ledger).record("file-1", EXPIRY);
    }

    @Test
    void theEndOfACallRecordsAFileWithoutAnyRequest() {
        files.record("file-1", EXPIRY);

        server.verify();
        verify(ledger).record("file-1", EXPIRY);
    }

    @Test
    void coversMimeExtensionsMalformedBodiesUploadIoPollErrorsAndLedgerFailure() {
        server.expect(requestTo(FILES)).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(UPLOADED, MediaType.APPLICATION_JSON));
        pollAnswers(ACTIVE);
        assertThat(files.uploadAndWait(video(), "video/quicktime", MODEL, 1, NO_DEADLINE)).isEqualTo("file-1");
        server.verify();
        server.reset();

        server.expect(requestTo(FILES)).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(UPLOADED, MediaType.APPLICATION_JSON));
        pollAnswers(ACTIVE);
        assertThat(files.uploadAndWait(video(), "video/x-msvideo", MODEL, 1, left(Duration.ofSeconds(400))))
                .isEqualTo("file-1");
        server.verify();
        server.reset();

        server.expect(requestTo(FILES)).andExpect(method(HttpMethod.POST))
                .andRespond(withException(new IOException("reset")));
        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, NO_DEADLINE))
                .isInstanceOf(ArkFileFailure.class);
        server.verify();
        server.reset();

        server.expect(requestTo(FILES)).andExpect(method(HttpMethod.POST))
                .andRespond(withException(new java.net.http.HttpTimeoutException("timed out")));
        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, left(Duration.ofSeconds(5))))
                .isInstanceOf(ArkFileDeadline.class);
        server.verify();
        server.reset();

        server.expect(requestTo(FILES)).andExpect(method(HttpMethod.POST)).andRespond(req -> {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        });
        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, NO_DEADLINE))
                .isInstanceOf(IllegalStateException.class);
        assertThat(Thread.interrupted()).isTrue();
        server.verify();
        server.reset();

        server.expect(requestTo(FILES)).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("not-json", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, NO_DEADLINE))
                .isInstanceOf(ArkFileFailure.class);
        server.verify();
        server.reset();

        server.expect(requestTo(FILES)).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("[1,2]", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, NO_DEADLINE))
                .isInstanceOf(ArkFileFailure.class);
        server.verify();
        server.reset();

        server.expect(requestTo(FILES)).andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"id\":\"   \"}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, NO_DEADLINE))
                .isInstanceOf(ArkFileFailure.class);
        server.verify();
        server.reset();

        uploadAnswers();
        server.expect(requestTo(FILE)).andExpect(method(HttpMethod.GET))
                .andRespond(withException(new IOException("reset")));
        deleteAnswers(HttpStatus.OK);
        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, NO_DEADLINE))
                .isInstanceOf(ArkFileFailure.class);
        server.verify();
        server.reset();

        uploadAnswers();
        server.expect(requestTo(FILE)).andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        deleteAnswers(HttpStatus.OK);
        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1, NO_DEADLINE))
                .isInstanceOf(ArkFileFailure.class);
        server.verify();
        server.reset();

        uploadAnswers();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        assertThatThrownBy(() -> files.uploadAndWait(video(), "video/mp4", MODEL, 1,
                () -> calls.getAndIncrement() == 0 ? Optional.of(Duration.ofSeconds(10))
                        : Optional.of(Duration.ofMillis(500))))
                .isInstanceOf(ArkFileDeadline.class);
        verify(ledger).record("file-1", EXPIRY);

        doThrow(new org.springframework.dao.DataAccessResourceFailureException("db down"))
                .when(ledger).record("file-fail", EXPIRY);
        files.record("file-fail", EXPIRY);
        server.verify();
    }
}
