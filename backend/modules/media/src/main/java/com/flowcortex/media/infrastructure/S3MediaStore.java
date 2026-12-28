package com.flowcortex.media.infrastructure;

import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.media.application.MediaProperties;
import com.flowcortex.shared.web.LocalizedMessage;
import java.io.InputStream;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.SdkHttpRequest;
import software.amazon.awssdk.http.auth.aws.signer.AwsV4FamilyHttpSigner.AuthLocation;
import software.amazon.awssdk.http.auth.aws.signer.AwsV4HttpSigner;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.Tag;
import software.amazon.awssdk.services.s3.model.Tagging;
import software.amazon.awssdk.services.s3.model.TaggingDirective;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;

/**
 * The object store, through two clients: one on the internal endpoint for the server's own
 * calls, one that signs URLs for the public endpoint the member's browser reaches. A URL signed
 * for the internal host would not resolve outside the container network.
 */
@Component
public class S3MediaStore implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(S3MediaStore.class);
    /** Signed, but set by the browser itself; a script may not set them. */
    private static final Set<String> SET_BY_THE_BROWSER = Set.of("host", "content-length");
    private static final String RETENTION_TAG_KEY = "flowcortex-retention";
    /** Retention value of a run input's copy; the media bucket's lifecycle rule keys on it. */
    public static final String RUN_INPUT_RETENTION = "run-input";
    static final String RUN_INPUT_TAG = RETENTION_TAG_KEY + "=" + RUN_INPUT_RETENTION;

    private final S3Client client;
    private final S3Presigner presigner;
    private final Duration copyTimeout;
    private final Region region;
    private final AwsCredentialsProvider credentials;
    private final boolean fixedKeys;

    public S3MediaStore(MediaProperties properties) {
        MediaProperties.S3 s3 = properties.s3();
        this.copyTimeout = s3.copyTimeout();
        this.region = Region.of(s3.region());
        this.credentials = credentials(s3);
        this.fixedKeys = hasFixedKeys(s3);
        S3Configuration addressing = S3Configuration.builder().pathStyleAccessEnabled(s3.pathStyle()).build();

        S3ClientBuilder clientBuilder = S3Client.builder()
                .region(region)
                .credentialsProvider(credentials)
                .serviceConfiguration(addressing)
                .overrideConfiguration(timeouts -> timeouts
                        .apiCallTimeout(s3.apiCallTimeout())
                        .apiCallAttemptTimeout(s3.apiCallAttemptTimeout()));
        endpoint(s3.endpoint()).ifPresent(clientBuilder::endpointOverride);
        this.client = clientBuilder.build();

        S3Presigner.Builder presignerBuilder = S3Presigner.builder()
                .region(region)
                .credentialsProvider(credentials)
                .serviceConfiguration(addressing);
        endpoint(s3.publicEndpoint()).ifPresent(presignerBuilder::endpointOverride);
        this.presigner = presignerBuilder.build();
    }

    /** A signed PUT of exactly {@code contentLength} bytes of {@code contentType}; {@code headers} are what the caller must send. */
    public PresignedPut presignPut(String bucket, String key, String contentType, long contentLength, Duration ttl) {
        PutObjectRequest put = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(contentType)
                .contentLength(contentLength)
                .build();
        PresignedPutObjectRequest signed = presigner.presignPutObject(request -> request
                .signatureDuration(ttl)
                .putObjectRequest(put));
        Map<String, String> headers = new LinkedHashMap<>();
        signed.signedHeaders().forEach((name, values) -> {
            if (!SET_BY_THE_BROWSER.contains(name.toLowerCase(Locale.ROOT))) {
                headers.put(canonicalName(name), String.join(",", values));
            }
        });
        return new PresignedPut(signed.url().toString(), headers, signed.expiration());
    }

    /** A signed GET of {@code key} whose response carries {@code contentDisposition}. */
    public PresignedGet presignGet(String bucket, String key, String contentDisposition, Duration ttl) {
        PresignedGetObjectRequest signed = presigner.presignGetObject(request -> request
                .signatureDuration(ttl)
                .getObjectRequest(get -> get.bucket(bucket).key(key).responseContentDisposition(contentDisposition)));
        return new PresignedGet(signed.url().toString(), signed.expiration());
    }

    /** Whether the store signs with configured keys; a role's keys change and may end before a day does. */
    public boolean signsForDay() {
        return fixedKeys;
    }

    /**
     * As {@link #presignGet}, but signed as of {@code dayStart} and working for {@code life} from then, so every
     * server hands out the same address for one object all day. Only where {@link #signsForDay}.
     */
    public PresignedGet presignGetForDay(String bucket, String key, String contentDisposition, Instant dayStart,
            Duration life) {
        // The presigner builds the address but always signs as of now: drop its signature and sign again.
        SdkHttpRequest signedNow = presigner.presignGetObject(request -> request
                        .signatureDuration(life)
                        .getObjectRequest(get -> get.bucket(bucket).key(key)
                                .responseContentDisposition(contentDisposition)))
                .httpRequest();
        SdkHttpRequest.Builder unsigned = signedNow.toBuilder();
        signedNow.rawQueryParameters().keySet().stream()
                .filter(name -> name.startsWith("X-Amz-"))
                .forEach(unsigned::removeQueryParameter);
        SdkHttpRequest signed = AwsV4HttpSigner.create().sign(request -> request
                        .identity(credentials.resolveCredentials())
                        .request(unsigned.build())
                        .putProperty(AwsV4HttpSigner.SERVICE_SIGNING_NAME, "s3")
                        .putProperty(AwsV4HttpSigner.REGION_NAME, region.id())
                        .putProperty(AwsV4HttpSigner.AUTH_LOCATION, AuthLocation.QUERY_STRING)
                        .putProperty(AwsV4HttpSigner.EXPIRATION_DURATION, life)
                        .putProperty(AwsV4HttpSigner.SIGNING_CLOCK, Clock.fixed(dayStart, ZoneOffset.UTC))
                        .putProperty(AwsV4HttpSigner.PAYLOAD_SIGNING_ENABLED, false)
                        .putProperty(AwsV4HttpSigner.DOUBLE_URL_ENCODE, false)
                        .putProperty(AwsV4HttpSigner.NORMALIZE_PATH, false))
                .request();
        return new PresignedGet(signed.getUri().toString(), dayStart.plus(life));
    }

    /**
     * Writes {@code bytes} at {@code key}, replacing any object there.
     * @throws software.amazon.awssdk.core.exception.SdkException if the store does not take the write
     */
    public void put(String bucket, String key, String contentType, byte[] bytes) {
        client.putObject(request -> request.bucket(bucket).key(key).contentType(contentType),
                RequestBody.fromBytes(bytes));
    }

    /**
     * The object's bytes as a stream the caller must close; closing before the end aborts the
     * connection instead of downloading the rest of the object.
     * @throws software.amazon.awssdk.core.exception.SdkException if the object cannot be opened
     */
    public InputStream open(String bucket, String key) {
        return new AbortingOnEarlyClose(client.getObject(request -> request.bucket(bucket).key(key)));
    }

    /**
     * As {@link #put(String, String, String, byte[])}, but the object carries only
     * {@code flowcortex-retention=<retention>}. Bounded by the copy timeout like {@link #copy}: moving
     * an image of several megabytes outlasts the client's default per-attempt timeout.
     * @throws software.amazon.awssdk.core.exception.SdkException if the store does not take the write
     */
    public void put(String bucket, String key, String contentType, byte[] bytes, String retention) {
        client.putObject(request -> request.bucket(bucket).key(key).contentType(contentType)
                        .tagging(RETENTION_TAG_KEY + "=" + retention)
                        .overrideConfiguration(timeouts -> timeouts
                                .apiCallTimeout(copyTimeout)
                                .apiCallAttemptTimeout(copyTimeout)),
                RequestBody.fromBytes(bytes));
    }

    /**
     * At most the first {@code maxBytes + 1} bytes of the object, so a caller can tell an object over its
     * cap from one at it without reading the rest. Bounded by the copy timeout like {@link #copy}.
     * @throws UploadRejectedException on field {@code uploadIds} if there is no object at {@code key}
     */
    public byte[] read(String bucket, String key, int maxBytes) {
        try {
            return client.getObjectAsBytes(request -> request.bucket(bucket).key(key)
                    .range("bytes=0-" + maxBytes)
                    .overrideConfiguration(timeouts -> timeouts
                            .apiCallTimeout(copyTimeout)
                            .apiCallAttemptTimeout(copyTimeout))).asByteArray();
        } catch (NoSuchKeyException e) {
            LOG.info("Upload refused at run start: bucket={} key={} reason=gone before read", bucket, key);
            throw new UploadRejectedException("uploadIds", new LocalizedMessage("upload.again"));
        }
    }

    /** @throws software.amazon.awssdk.core.exception.SdkException if the bucket cannot be reached or does not exist */
    public void headBucket(String bucket) {
        client.headBucket(request -> request.bucket(bucket));
    }

    /** The object's size and type, or empty if there is no object at {@code key}. */
    public Optional<StoredObject> head(String bucket, String key) {
        try {
            HeadObjectResponse head = client.headObject(request -> request.bucket(bucket).key(key));
            return Optional.of(new StoredObject(head.contentLength(), head.contentType(), head.checksumSHA256()));
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        }
    }

    /** At most the first {@code length} bytes of the object (a ranged GET), or empty if there is no object at {@code key}. */
    public Optional<byte[]> readPrefix(String bucket, String key, int length) {
        try {
            return Optional.of(client.getObjectAsBytes(request -> request
                    .bucket(bucket).key(key).range("bytes=0-" + (length - 1))).asByteArray());
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        }
    }

    /**
     * A server-side copy of an upload into a run's inputs; nothing streams through this process. The
     * copy carries only {@value #RUN_INPUT_TAG}, which the media bucket's lifecycle rule expires by. Bounded
     * by the copy timeout rather than the client's API-call timeouts: its duration grows with the object.
     * @throws UploadRejectedException on field {@code uploadIds} if the upload is gone
     */
    public void copy(String sourceBucket, String sourceKey, String targetBucket, String targetKey) {
        copyTagged(sourceBucket, sourceKey, targetBucket, targetKey, RUN_INPUT_TAG);
    }

    /** As {@link #copy(String, String, String, String)}, but the copy carries only {@code flowcortex-retention=<retention>}. */
    public void copy(String sourceBucket, String sourceKey, String targetBucket, String targetKey,
            String retention) {
        copyTagged(sourceBucket, sourceKey, targetBucket, targetKey, RETENTION_TAG_KEY + "=" + retention);
    }

    /**
     * A server-side copy that carries no tags, so a worker output copied into another run does not pick up
     * the run-input expiry tag. Worker outputs have no tags to keep, and copying tags would need tagging
     * grants the backend does not hold. Bounded by the copy timeout like {@link #copy(String, String, String, String)}.
     * @throws UploadRejectedException on field {@code uploadIds} if the source object is gone
     * @throws IllegalStateException if the store denies the copy, which means the backend policy lacks a grant
     */
    public void copyWithoutTags(String sourceBucket, String sourceKey, String targetBucket, String targetKey) {
        try {
            client.copyObject(request -> request
                    .sourceBucket(sourceBucket).sourceKey(sourceKey)
                    .destinationBucket(targetBucket).destinationKey(targetKey)
                    .tagging(Tagging.builder().tagSet(List.of()).build())
                    .taggingDirective(TaggingDirective.REPLACE)
                    .overrideConfiguration(timeouts -> timeouts
                            .apiCallTimeout(copyTimeout)
                            .apiCallAttemptTimeout(copyTimeout)));
        } catch (NoSuchKeyException e) {
            LOG.info("Copy refused: bucket={} key={} reason=gone before copy", sourceBucket, sourceKey);
            throw new UploadRejectedException("uploadIds", new LocalizedMessage("upload.again"));
        } catch (S3Exception e) {
            throw deniedCopy(e, sourceBucket, sourceKey, targetBucket, targetKey);
        }
    }

    /** Replaces every tag of the object with {@code flowcortex-retention=<retention>}. */
    public void retag(String bucket, String key, String retention) {
        client.putObjectTagging(request -> request.bucket(bucket).key(key)
                .tagging(Tagging.builder()
                        .tagSet(Tag.builder().key(RETENTION_TAG_KEY).value(retention).build())
                        .build()));
    }

    private void copyTagged(String sourceBucket, String sourceKey, String targetBucket, String targetKey,
            String tagging) {
        try {
            client.copyObject(request -> request
                    .sourceBucket(sourceBucket).sourceKey(sourceKey)
                    .destinationBucket(targetBucket).destinationKey(targetKey)
                    .tagging(tagging)
                    .taggingDirective(TaggingDirective.REPLACE)
                    .overrideConfiguration(timeouts -> timeouts
                            .apiCallTimeout(copyTimeout)
                            .apiCallAttemptTimeout(copyTimeout)));
        } catch (NoSuchKeyException e) {
            LOG.info("Upload refused at run start: bucket={} key={} reason=gone before copy", sourceBucket, sourceKey);
            throw new UploadRejectedException("uploadIds", new LocalizedMessage("upload.again"));
        } catch (S3Exception e) {
            throw deniedCopy(e, sourceBucket, sourceKey, targetBucket, targetKey);
        }
    }

    /** A 403 is a policy gap, not a transient fault: log it as configuration; any other status is rethrown as is. */
    private static RuntimeException deniedCopy(S3Exception e, String sourceBucket, String sourceKey,
            String targetBucket, String targetKey) {
        if (e.statusCode() != 403) {
            return e;
        }
        LOG.error("Object store denied a copy, so the backend's store policy is missing a grant: from={}/{} to={}/{}",
                sourceBucket, sourceKey, targetBucket, targetKey, e);
        return new IllegalStateException("The object store denied copying " + sourceBucket + "/" + sourceKey
                + " to " + targetBucket + "/" + targetKey + "; check the backend store policy", e);
    }

    @Override
    public void close() {
        presigner.close();
        client.close();
    }

    private static AwsCredentialsProvider credentials(MediaProperties.S3 s3) {
        if (!hasFixedKeys(s3)) {
            return DefaultCredentialsProvider.builder().build();
        }
        return StaticCredentialsProvider.create(AwsBasicCredentials.create(s3.accessKey(), s3.secretKey()));
    }

    private static boolean hasFixedKeys(MediaProperties.S3 s3) {
        return s3.accessKey() != null && !s3.accessKey().isBlank();
    }

    private static Optional<URI> endpoint(String value) {
        return value == null || value.isBlank() ? Optional.empty() : Optional.of(URI.create(value));
    }

    private static String canonicalName(String header) {
        return Arrays.stream(header.split("-"))
                .map(part -> part.isEmpty() ? part : Character.toUpperCase(part.charAt(0)) + part.substring(1))
                .collect(Collectors.joining("-"));
    }

    /** A presigned upload: the URL, the headers the PUT must carry, and when the URL stops working. */
    public record PresignedPut(String url, Map<String, String> headers, Instant expiresAt) {

        /** Without the URL: it grants the upload to whoever holds it until it expires. */
        @Override
        public String toString() {
            return "PresignedPut[url=<redacted>, headers=" + headers + ", expiresAt=" + expiresAt + "]";
        }
    }

    /** A presigned download and when it stops working. */
    public record PresignedGet(String url, Instant expiresAt) {

        /** Without the URL: it grants the download to whoever holds it until it expires. */
        @Override
        public String toString() {
            return "PresignedGet[url=<redacted>, expiresAt=" + expiresAt + "]";
        }
    }

    public record StoredObject(long size, String contentType, String checksum) {

        public StoredObject(long size, String contentType) {
            this(size, contentType, null);
        }
    }
}
