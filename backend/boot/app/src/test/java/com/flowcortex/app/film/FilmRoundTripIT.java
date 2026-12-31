package com.flowcortex.app.film;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.flowcortex.app.media.ImageFixtures;
import com.flowcortex.app.workflow.AbstractWorkflowHttpIT;
import com.flowcortex.film.application.FilmProperties;
import com.flowcortex.film.application.FilmService;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.PeopleConsent;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.jobs.api.ClusterJob;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.image.GeneratedImage;
import com.flowcortex.llm.api.image.ImageGeneration;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.space.api.PersonalSpaces;
import com.flowcortex.trash.application.TrashItemActions;
import com.flowcortex.trash.domain.TrashRequestRules.ItemRef;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.application.StepClosingTestConfig;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import javax.imageio.ImageIO;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Object;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A story becomes a finished film over HTTP, with this test as the speech, clip and media workers and fake script and
 * picture models.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.film.enabled=true",
        "flowcortex.credits.enabled=true",
        "flowcortex.film.clips-at-once=6",
        "flowcortex.llm.gemini.api-key=",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
@Import(StepClosingTestConfig.class)
class FilmRoundTripIT extends AbstractWorkflowHttpIT {

    private static final Duration WAIT = Duration.ofSeconds(90);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> QUEUES = List.of("provider.jobs", "provider.video.jobs", "media.jobs",
            "media.render.jobs", "media.audio.jobs");
    private static final List<Integer> SECONDS = List.of(6, 5, 4, 8);
    private static final String SCRIPT = """
            {"title":"Chiếc đèn lồng của bà","narratorVoice":"v3","leftOut":[],
             "characters":[{"id":"girl","name":"Bé Na","look":"A six year old girl in a yellow dress"},
                           {"id":"gran","name":"Bà","look":"An old woman with grey hair in a brown blouse"}],
             "places":[{"id":"house","name":"Hiên nhà","look":"A wooden porch with a bamboo chair"},
                       {"id":"yard","name":"Sân","look":"A brick yard under a starfruit tree"}],
             "scenes":[
              {"place":"house","seconds":6,"time":"night","summary":"Na chờ","picture":"A frame","motion":"Slowly",
               "cast":["girl"],"lines":[{"speaker":"narrator","text":"Tối đó bé Na ngồi chờ bà.","manner":"warm"}]},
              {"place":"house","seconds":5,"time":"night","summary":"Bà làm đèn","picture":"A frame",
               "motion":"Slowly","cast":["gran"],
               "lines":[{"speaker":"gran","text":"Bà làm đèn cho con đây.","manner":"warm"}]},
              {"place":"yard","seconds":4,"time":"night","summary":"Đèn đẹp","picture":"A frame","motion":"Slowly",
               "cast":["girl"],"lines":[{"speaker":"girl","text":"Đèn đẹp quá bà ơi!","manner":"warm"}]},
              {"place":"yard","seconds":8,"time":"night","summary":"Rước đèn","picture":"A frame","motion":"Slowly",
               "cast":["gran"],
               "lines":[{"speaker":"narrator","text":"Hai bà cháu rước đèn quanh sân.","manner":"warm"}]}]}
            """;

    @MockitoBean
    private ImageGeneration images;

    @MockitoBean
    private LlmSlots llm;

    @Autowired
    private FilmService films;

    @Autowired
    private List<ClusterJob> jobs;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RabbitTemplate rabbit;

    @Autowired
    private AmqpAdmin amqpAdmin;

    private final List<JsonNode> received = new ArrayList<>();
    private boolean failNextClip;
    /** A media step that fails the next time it is asked for. */
    private String failOnce;
    private boolean holdClips;
    private final List<JsonNode> held = new ArrayList<>();
    /** Lines are heard beside everything else, so their jobs are not among the {@code received} ones. */
    private boolean answerHearings = true;
    /** The owner of whose films one hearing fails. */
    private UUID failHearingOf;
    /** What the voice adds to every line. */
    private String heardToo = "";
    /** The next clip whose frames are asked for has no picture. */
    private boolean noFramesOnce;
    /** What the model was asked about clips, or by the film assistant. */
    private final List<LlmSlotRequest> looked = new CopyOnWriteArrayList<>();
    private Object properties;

    @Autowired
    private FilmStore store;

    @Autowired
    private PersonalSpaces personalSpaces;

    @Autowired
    private StepClosingTestConfig.StepCloser stepCloser;

    /** A real 16:9 picture: the server reads it to see that a clip can open on it. */
    private static byte[] picture() {
        return picture(64);
    }

    private static byte[] picture(int width) {
        return picture(width, width * 9 / 16);
    }

    private static byte[] picture(int width, int height) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    @BeforeEach
    void prepare() {
        properties = ReflectionTestUtils.getField(films, "properties");
        when(images.providerOf(anyString())).thenReturn(Optional.of("gemini-image"));
        when(images.worstCase()).thenReturn(Duration.ofSeconds(60));
        when(images.generate(anyString(), any())).thenReturn(new ImageOutcome.Generated(
                List.of(new GeneratedImage(picture(), "image/png"))));
        when(llm.canServe(anyString())).thenReturn(true);
        when(llm.generateJson(any(com.flowcortex.llm.api.LlmSlotRequest.class)))
                .thenReturn(new LlmJsonResult.Answered(SCRIPT, "fake", 1, 1));
        QUEUES.forEach(queue -> amqpAdmin.purgeQueue(queue, false));
        // A cached context of another class may run a live job runner over the shared database; only this test sweeps.
        jdbc.update("UPDATE scheduled_job SET next_run_at = now() + interval '1 day', lease_token = NULL, "
                + "lease_owner = NULL, lease_until = NULL WHERE name IN ('film.drive', 'film.check')");
    }

    @AfterEach
    void switchBackOn() {
        ReflectionTestUtils.setField(films, "properties", properties);
        jdbc.update("UPDATE scheduled_job SET next_run_at = now() WHERE name IN ('film.drive', 'film.check')");
    }

    @Test
    void aStoryBecomesAFilmAsLongAsItsScenesWithOneFailedClipMadeAgain() throws Exception {
        UserView owner = fundedMember("film-round-trip", 100_000);
        String token = loginAs(owner);
        JsonNode estimate = read(get("/api/v1/films/estimate", token, String.class));
        long highest = estimate.path("highestCredits").asLong();
        assertThat(estimate.path("expectedCredits").asLong()).isPositive().isLessThanOrEqualTo(highest);
        assertThat(estimate.path("shootSecondCredits").asLong()).isPositive();

        Map<String, Object> start = Map.of("requestKey", "one-press", "story", "Bà làm đèn cho Na.",
                "ceilingCredits", highest);
        String id = create(token, start);
        assertThat(create(token, start)).isEqualTo(id);
        assertThat(count("SELECT count(*) FROM film WHERE owner_id = ?", owner.id())).isEqualTo(1);

        JsonNode storyboard = work(token, id, film -> offers(film, "SHOOT"));
        assertThat(storyboard.path("status").asString()).isEqualTo("STORYBOARD");
        assertThat(storyboard.path("progress").path("storyboardDone").asInt()).isEqualTo(12);
        assertThat(runsLike(owner, "film:%:CLIP:%")).isZero();
        long shoot = storyboard.path("shootCredits").asLong();

        String stranger = loginAs(newUser("film-stranger"));
        assertThat(get("/api/v1/films/" + id, stranger, String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post("/api/v1/films/" + id + "/shoot", stranger, Map.of("credits", shoot), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post("/api/v1/films/" + id + "/shoot", token, Map.of("credits", shoot - 1), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        failNextClip = true;
        for (int press = 0; press < 2; press++) {
            ResponseEntity<String> pressed = post("/api/v1/films/" + id + "/shoot", token, Map.of("credits", shoot),
                    String.class);
            assertThat(pressed.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
            assertThat(JSON.readTree(pressed.getBody()).path("status").asString()).isEqualTo("SHOOTING");
        }
        JsonNode stopped = work(token, id, film -> offers(film, "RESUME"));
        assertThat(stopped.path("status").asString()).isEqualTo("STORYBOARD");
        // The failed clip stops no other: the three beside it are made.
        assertThat(stopped.path("progress").path("clipsDone").asInt()).isEqualTo(3);
        assertThat(stopped.path("scenes")).extracting(scene -> scene.path("clip").path("state").asString())
                .containsOnlyOnce("FAILED");
        assertThat(runsLike(owner, "film:%:CLIP:%")).isEqualTo(4);

        // Switched off, the routes refuse and the work already agreed to is still finished.
        long left = stopped.path("shootCredits").asLong();
        assertThat(post("/api/v1/films/" + id + "/resume", token, Map.of("credits", left), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        ReflectionTestUtils.setField(films, "properties", new FilmProperties(false, "nano-banana-2-lite",
                "vertical_ad_clip_v2", "720p", "vi_voice_v1", List.of(), 3, 4, 2, 2, 20, true, 100));
        assertThat(get("/api/v1/films/" + id, token, String.class).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(post("/api/v1/films", token, Map.of("requestKey", "off", "story", "s"), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        workUntil(() -> count("SELECT count(*) FROM film_take t JOIN film f ON f.id = t.film_id "
                + "WHERE f.owner_id = ? AND t.item_kind = 'cut' AND t.status = 'succeeded'", owner.id()) == 1);
        ReflectionTestUtils.setField(films, "properties", properties);

        JsonNode done = read(get("/api/v1/films/" + id, token, String.class));
        assertThat(done.path("status").asString()).isEqualTo("DONE");
        assertThat(done.path("seconds").asInt()).isEqualTo(23);
        assertThat(done.path("film").path("durationMs").asInt()).isEqualTo(23_000);
        assertThat(done.path("film").path("playUrl").asString()).isNotBlank();
        assertThat(done.path("film").path("downloadUrl").asString()).contains("attachment");
        assertThat(runsLike(owner, "film:%:CLIP:%")).isEqualTo(5);
        assertThat(runsLike(owner, "film:%:TRACK:%")).isEqualTo(1);
        assertThat(runsLike(owner, "film:%:JOIN:%")).isEqualTo(1);
        assertThat(runsLike(owner, "film:%:MIX:%")).isEqualTo(1);
        assertThat(runsLike(owner, "film:%:CUT:%")).isEqualTo(1);
        assertThat(count("SELECT COALESCE(SUM(CASE WHEN kind = 'debit' THEN amount ELSE -amount END), 0) "
                + "FROM credit_ledger WHERE user_id = ? AND run_id IS NOT NULL", owner.id()))
                .isEqualTo(done.path("spentCredits").asLong());

        // The finished film is the one thing the library gets.
        UUID cut = jdbc.queryForObject("SELECT t.run_id FROM film_take t JOIN film f ON f.id = t.film_id "
                + "WHERE f.owner_id = ? AND t.item_kind = 'cut'", UUID.class, owner.id());
        workUntil(() -> jdbc.queryForObject("SELECT count(*) FROM space_asset_registration WHERE source_id = ? "
                + "AND source_type = 'run_outputs' AND status = 'done'", Long.class, cut) == 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM space_asset WHERE run_id = ?", Long.class, cut))
                .isEqualTo(1);

        JsonNode clip = job("generate_video");
        assertThat(clip.path("inputs").size()).isEqualTo(1);
        assertThat(clip.path("inputs").get(0).path("key").asString()).isEqualTo("image");
        assertThat(clip.path("params").path("payload").path("firstFrameKey").asString()).isEqualTo("image");
        assertThat(clip.path("params").path("payload").path("fitFirstFrame").asBoolean()).isTrue();
        assertThat(clip.path("params").path("payload").path("aspectRatio").asString()).isEqualTo("16:9");
        JsonNode track = job("timeline_audio");
        assertThat(track.path("params").path("trackSec").asInt()).isEqualTo(23);
        assertThat(track.path("params").path("clips").get(0).path("start").asDouble()).isEqualTo(0.25);
        JsonNode join = job("concat_video");
        assertThat(join.path("params").path("clipSeconds")).extracting(JsonNode::asInt)
                .containsExactlyElementsOf(SECONDS);
        assertThat(join.path("params").path("fit").asString()).isEqualTo("cover");
        assertThat(join.path("params").path("dropAudio").asBoolean()).isTrue();
        assertThat(join.path("inputs")).extracting(input -> input.path("key").asString())
                .containsExactly("clip_1", "clip_2", "clip_3", "clip_4");
        JsonNode mix = job("compose_dub");
        assertThat(mix.path("params").path("filmMix").asBoolean()).isTrue();
        assertThat(mix.path("inputs")).extracting(input -> input.path("key").asString())
                .containsExactlyInAnyOrder("video", "voice");
        JsonNode captions = job("caption_burn");
        assertThat(captions.path("params").path("words").get(0).path("word").asString()).isEqualTo("Tối");
    }

    /** One second of a tone, as a WAV file that every decoder reads. */
    private static byte[] sound() {
        byte[] samples = new byte[16_000];
        for (int i = 0; i < samples.length / 2; i++) {
            int value = (int) (8000 * Math.sin(2 * Math.PI * 440 * i / 8000));
            samples[2 * i] = (byte) value;
            samples[2 * i + 1] = (byte) (value >> 8);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            AudioSystem.write(new AudioInputStream(new ByteArrayInputStream(samples),
                    new AudioFormat(8000, 16, 1, true, false), samples.length / 2), AudioFileFormat.Type.WAVE, out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static Map<String, Object> withMusic(String key, UUID music) {
        return Map.of("requestKey", key, "story", "Bà làm đèn cho Na.", "ceilingCredits", 100_000, "music", music);
    }

    private static void delete(String bucket, String key) {
        try (S3Client objects = objectStore()) {
            objects.deleteObject(request -> request.bucket(bucket).key(key));
        }
    }

    private JsonNode shot(String token, JsonNode board) throws Exception {
        String id = board.path("id").asString();
        assertThat(post("/api/v1/films/" + id + "/shoot", token,
                Map.of("credits", board.path("shootCredits").asLong()), String.class).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
        return work(token, id, film -> "DONE".equals(film.path("status").asString()));
    }

    @Test
    void aFilmPlaysItsOwnersMusicAndIsFinishedWithoutItAtTheSamePriceOnceTheFileIsGone() throws Exception {
        UserView owner = fundedMember("film-own-music", 100_000);
        String token = loginAs(owner);
        JsonNode plain = storyboard(token);
        UUID given = upload(owner, "audio/wav", sound());
        JsonNode board = work(token, create(token, withMusic("own", given)), film -> offers(film, "SHOOT"));
        UUID filmId = UUID.fromString(board.path("id").asString());
        UUID copy = store.find(filmId).orElseThrow().ownMusic();

        assertThat(board.path("music").asString()).isEqualTo("own");
        assertThat(board.path("musicUrl").asString()).contains("content/film/" + copy + "?");
        assertThat(board.path("spentCredits").asLong()).isEqualTo(plain.path("spentCredits").asLong());
        assertThat(board.path("shootCredits").asLong()).isEqualTo(plain.path("shootCredits").asLong());
        assertThat(retention("content/film/" + copy)).isEqualTo("content");
        assertThat(jdbc.queryForObject("SELECT film::text FROM film WHERE id = ?", String.class, filmId))
                .doesNotContain(given.toString());

        // The film no longer needs the upload.
        delete(UPLOAD_BUCKET, owner.id() + "/" + given);
        JsonNode done = shot(token, board);
        assertThat(job("compose_dub").path("inputs")).extracting(input -> input.path("key").asString())
                .containsExactlyInAnyOrder("video", "voice", "background");
        assertThat(call(HttpMethod.PUT, "/api/v1/admin/films/" + filmId + "/sample", token, null))
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);

        JsonNode second = work(token, create(token, withMusic("gone", upload(owner, "audio/wav", sound()))),
                film -> offers(film, "SHOOT"));
        UUID secondId = UUID.fromString(second.path("id").asString());
        delete(MEDIA_BUCKET, "content/film/" + store.find(secondId).orElseThrow().ownMusic());
        received.clear();
        JsonNode silent = shot(token, second);
        assertThat(job("compose_dub").path("inputs")).extracting(input -> input.path("key").asString())
                .containsExactlyInAnyOrder("video", "voice");
        assertThat(silent.path("music").isString()).isFalse();
        assertThat(silent.path("musicUrl").isString()).isFalse();
        assertThat(silent.path("spentCredits").asLong()).isEqualTo(done.path("spentCredits").asLong());
        assertThat(runsLike(owner, "film:%:MIX:%")).isEqualTo(2);

        assertThat(call(HttpMethod.DELETE, "/api/v1/films/" + filmId, token, null))
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(trash.purge(owner.id(), new ItemRef("film", filmId.toString())).status())
                .isEqualTo(TrashItemActions.Status.SUCCEEDED);
        workUntil(() -> "content-pending".equals(retention("content/film/" + copy)));
    }

    @Test
    void aStartWithAFileThatIsNoSoundOrOfAnotherMemberMakesNoFilmAndNoFile() throws Exception {
        UserView owner = fundedMember("film-no-sound", 100_000);
        String token = loginAs(owner);
        List<UUID> unusable = List.of(
                upload(owner, "audio/mpeg", "Lời bài hát, không phải nhạc".getBytes(StandardCharsets.UTF_8)),
                upload(owner, "image/png", picture()),
                upload(newUser("film-no-sound-other"), "audio/wav", sound()), UUID.randomUUID());
        List<String> before = filmPictures();

        for (UUID music : unusable) {
            ResponseEntity<String> refused = post("/api/v1/films", token, withMusic("music-" + music, music),
                    String.class);
            assertThat(refused.getStatusCode()).as(refused.getBody()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        }

        assertThat(filmPictures()).containsExactlyInAnyOrderElementsOf(before);
        assertThat(count("SELECT count(*) FROM film WHERE owner_id = ?", owner.id())).isZero();
        assertThat(ledger(owner)).isZero();
    }

    private static UUID upload(UserView owner, byte[] bytes) {
        return upload(owner, "image/png", bytes);
    }

    private static UUID upload(UserView owner, String type, byte[] bytes) {
        UUID id = UUID.randomUUID();
        put(UPLOAD_BUCKET, owner.id() + "/" + id, type, bytes);
        return id;
    }

    private static void put(String bucket, String key, byte[] bytes) {
        put(bucket, key, "image/png", bytes);
    }

    private static void put(String bucket, String key, String type, byte[] bytes) {
        try (S3Client objects = objectStore()) {
            objects.putObject(request -> request.bucket(bucket).key(key).contentType(type),
                    RequestBody.fromBytes(bytes));
        }
    }

    private static List<String> filmPictures() {
        try (S3Client objects = objectStore()) {
            return objects.listObjectsV2Paginator(request -> request.bucket(MEDIA_BUCKET).prefix("content/film/"))
                    .contents().stream().map(S3Object::key).toList();
        }
    }

    private static Map<String, Object> drawnFrom(String key, List<UUID> pictures, Map<String, Object> answer) {
        return drawnFrom(key, pictures, List.of(), answer);
    }

    private static Map<String, Object> drawnFrom(String key, List<UUID> pictures, List<UUID> characters,
            Map<String, Object> answer) {
        return Map.of("requestKey", key, "story", "Bà làm đèn cho Na.", "ceilingCredits", 100_000,
                "pictures", pictures, "characters", characters, "realPeople", answer);
    }

    /** A character with one picture in this part of it, in the personal space of {@code owner}. */
    private UUID savedCharacter(UserView owner, String name, String role) {
        UUID space = personalSpaces.personalSpaceOf(owner.id());
        UUID asset = UUID.randomUUID();
        UUID character = UUID.randomUUID();
        put(MEDIA_BUCKET, portraitKey(character), picture(32));
        jdbc.update("INSERT INTO space_asset (id, space_id, owner_id, media_asset_id, source, kind, title, title_base, "
                + "title_version, bucket, object_key, mime_type, bytes, run_id, created_at) VALUES (?, ?, ?, ?, "
                + "'upload', 'image', 'portrait', 'portrait', 1, ?, ?, 'image/png', 100, ?, now())",
                asset, space, owner.id(), UUID.randomUUID(), MEDIA_BUCKET, portraitKey(character), UUID.randomUUID());
        jdbc.update("INSERT INTO space_entity (id, space_id, kind, handle, name, search_key, fields, version, "
                + "created_by, created_at, updated_at) VALUES (?, ?, 'character', ?, ?, 'key', "
                + "'{\"description\":\"Short hair\"}'::jsonb, 1, ?, now(), now())",
                character, space, "c-" + character.toString().substring(0, 8), name, owner.id());
        jdbc.update("INSERT INTO space_entity_part (id, entity_id, asset_id, role, sort, created_at) "
                + "VALUES (?, ?, ?, ?, 0, now())", UUID.randomUUID(), character, asset, role);
        return character;
    }

    private static String portraitKey(UUID character) {
        return "drive/it/" + character;
    }

    private void trashCharacter(UserView owner, UUID character) {
        jdbc.update("UPDATE space_entity SET name = 'Other', deleted_at = now(), deleted_by = ? WHERE id = ?",
                owner.id(), character);
    }

    @Test
    void aSheetIsDrawnFromTheFilmsOwnCopyOfAPictureAndTheConfirmationOutlivesTheFilm() throws Exception {
        List<ImageRequest> drawn = new CopyOnWriteArrayList<>();
        when(images.generate(anyString(), any())).thenAnswer(call -> {
            drawn.add(call.getArgument(1));
            return new ImageOutcome.Generated(List.of(new GeneratedImage(picture(), "image/png")));
        });
        when(llm.generateJson(any(LlmSlotRequest.class))).thenReturn(new LlmJsonResult.Answered(
                SCRIPT.replace("\"id\":\"girl\",", "\"id\":\"girl\",\"reference\":1,")
                        .replace("\"id\":\"gran\",", "\"id\":\"gran\",\"reference\":2,"), "fake", 1, 1));
        UserView owner = fundedMember("film-pictures", 100_000);
        String token = loginAs(owner);
        String plain = String.valueOf(storyboard(token).path("spentCredits").asLong());
        drawn.clear();
        UUID given = upload(owner, picture(96));
        UUID linh = savedCharacter(owner, "Linh", "portrait");
        Map<String, Object> start = drawnFrom("pictures", List.of(given), List.of(linh),
                Map.of("shown", true, "pictures", List.of(given), "confirmation", PeopleConsent.VI.text(),
                        "language", "vi"));
        String id = create(token, start);
        UUID filmId = UUID.fromString(id);
        assertThat(create(token, start)).isEqualTo(id);
        List<UUID> copies = store.references(filmId).stream().map(Film.Reference::id).toList();
        assertThat(copies).hasSize(2);

        // Neither the upload nor the library is needed any more.
        try (S3Client objects = objectStore()) {
            objects.deleteObject(request -> request.bucket(UPLOAD_BUCKET).key(owner.id() + "/" + given));
            objects.deleteObject(request -> request.bucket(MEDIA_BUCKET).key(portraitKey(linh)));
        }
        trashCharacter(owner, linh);
        JsonNode board = work(token, id, film -> offers(film, "SHOOT"));

        assertThat(store.references(filmId)).extracting(Film.Reference::name, Film.Reference::description)
                .containsExactly(tuple(null, null), tuple("Linh", "Short hair"));
        assertThat(jdbc.queryForObject("SELECT film::text FROM film WHERE id = ?", String.class, filmId))
                .doesNotContain("Linh", linh.toString());

        assertThat(String.valueOf(board.path("spentCredits").asLong())).isEqualTo(plain);
        assertThat(sheetsFromPictures(drawn)).hasSize(2);
        JsonNode girl = StreamSupport.stream(board.path("characters").spliterator(), false)
                .filter(it -> "Bé Na".equals(it.path("name").asString())).findFirst().orElseThrow();
        assertThat(post("/api/v1/films/" + id + "/items/" + girl.path("id").asString() + "/redo", token,
                Map.of("kind", "CHARACTER", "note", "a red dress", "after", 1, "credits",
                        girl.path("picture").path("retryCredits").asLong()), String.class).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
        work(token, id, film -> offers(film, "SHOOT") && sheetsFromPictures(drawn).size() == 3);
        assertThat(sheetsFromPictures(drawn)).allSatisfy(sheet -> assertThat(sheet.referenceImages()).hasSize(1));

        assertThat(copies).allSatisfy(copy -> assertThat(retention("content/film/" + copy)).isEqualTo("content"));
        assertThat(call(HttpMethod.DELETE, "/api/v1/films/" + id, token, null)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(trash.purge(owner.id(), new ItemRef("film", id)).status())
                .isEqualTo(TrashItemActions.Status.SUCCEEDED);
        // The purge gives the film's pictures up once it has committed.
        workUntil(() -> copies.stream()
                .allMatch(copy -> "content-pending".equals(retention("content/film/" + copy))));
        String route = "/api/v1/admin/films/" + id + "/people-confirmation";
        JsonNode confirmed = read(get(route, token, String.class));
        assertThat(confirmed.path("ownerId").asString()).isEqualTo(owner.id().toString());
        assertThat(confirmed.path("text").asString()).isEqualTo(PeopleConsent.VI.text());
        assertThat(confirmed.path("pictureIds")).extracting(JsonNode::asString)
                .containsExactly(copies.getFirst().toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_event WHERE action = "
                + "'film_confirmation.view' AND resource_id = ?", Long.class, id)).isEqualTo(1);
        // Even the role that holds nearly every other key may not read it.
        String staff = loginAs(userService.createUser(owner.id(), uniqueEmail("film-staff"), "password123", "Staff",
                "OPERATION_MANAGER"));
        assertThat(get(route, staff, String.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    private static String retention(String key) {
        try (S3Client objects = objectStore()) {
            return objects.getObjectTagging(request -> request.bucket(MEDIA_BUCKET).key(key)).tagSet().stream()
                    .filter(tag -> tag.key().equals("flowcortex-retention")).map(tag -> tag.value())
                    .findFirst().orElse(null);
        }
    }

    private static List<ImageRequest> sheetsFromPictures(List<ImageRequest> drawn) {
        return drawn.stream().filter(request -> request.prompt().contains("reference picture shows")).toList();
    }

    @Test
    void aRefusedStartWithPicturesLeavesNoFilmNoChargeAndNoFile() throws Exception {
        UserView owner = fundedMember("film-refused", 100_000);
        UserView other = newUser("film-refused-other");
        String token = loginAs(owner);
        Map<String, Object> nobody = Map.of("shown", false);
        UUID good = upload(owner, picture());
        List<String> before = filmPictures();

        for (Map<String, Object> start : List.of(
                drawnFrom("answer", List.of(good), Map.of()),
                drawnFrom("confirm", List.of(good), Map.of("shown", true, "pictures", List.of(good))),
                drawnFrom("foreign", List.of(good, upload(other, picture())), nobody),
                drawnFrom("size", List.of(upload(owner, noise()), upload(owner, noise())), nobody))) {
            ResponseEntity<String> refused = post("/api/v1/films", token, start, String.class);
            assertThat(refused.getStatusCode()).as(refused.getBody()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        }
        UUID trashed = savedCharacter(owner, "Mai", "portrait");
        trashCharacter(owner, trashed);
        List<UUID> unusable = List.of(savedCharacter(other, "Mai", "portrait"), trashed,
                savedCharacter(owner, "Mai", "style"), UUID.randomUUID());
        List<String> answers = new ArrayList<>();
        for (UUID character : unusable) {
            ResponseEntity<String> refused = post("/api/v1/films", token, drawnFrom("character-" + character,
                    List.of(good), List.of(savedCharacter(owner, "Linh", "portrait"), character), nobody),
                    String.class);
            assertThat(refused.getStatusCode()).as(refused.getBody()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
            answers.add(JSON.readTree(refused.getBody()).path("detail").asString());
        }
        // One answer for all of them: it tells nobody that a character exists.
        assertThat(answers).allSatisfy(answer -> assertThat(answer).contains("2").doesNotContain("Mai"))
                .containsOnly(answers.getFirst());
        jdbc.update("UPDATE credit_wallet SET balance = 0 WHERE user_id = ?", owner.id());
        assertThat(post("/api/v1/films", token, drawnFrom("poor", List.of(good), nobody), String.class)
                .getStatusCode().is4xxClientError()).isTrue();

        assertThat(filmPictures()).containsExactlyInAnyOrderElementsOf(before);
        assertThat(count("SELECT count(*) FROM film WHERE owner_id = ?", owner.id())).isZero();
        assertThat(ledger(owner)).isZero();
    }

    /** A picture of about 7 MB that no compression makes smaller. */
    private static byte[] noise() {
        BufferedImage image = new BufferedImage(1600, 1500, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(1);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, random.nextInt());
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    @Test
    void aFailedCaptionStepIsTheOnlyStepPaidAgain() throws Exception {
        UserView owner = fundedMember("film-captions-failed", 100_000);
        String token = loginAs(owner);
        JsonNode board = storyboard(token);
        String id = board.path("id").asString();
        failOnce = "caption_burn";

        assertThat(post("/api/v1/films/" + id + "/shoot", token,
                Map.of("credits", board.path("shootCredits").asLong()), String.class).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
        JsonNode stopped = work(token, id, film -> offers(film, "RESUME"));
        assertThat(stopped.path("status").asString()).isEqualTo("FAILED");
        assertThat(stopped.path("shootCredits").asLong()).isEqualTo(50);
        assertThat(ledger(owner)).isEqualTo(stopped.path("spentCredits").asLong());

        assertThat(post("/api/v1/films/" + id + "/resume", token, Map.of("credits", 50), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode done = work(token, id, film -> "DONE".equals(film.path("status").asString()));

        for (String step : List.of("TRACK", "JOIN", "MIX")) {
            assertThat(runsLike(owner, "film:%:" + step + ":%")).as(step).isEqualTo(1);
        }
        assertThat(runsLike(owner, "film:%:CUT:%")).isEqualTo(2);
        assertThat(done.path("spentCredits").asLong()).isEqualTo(stopped.path("spentCredits").asLong() + 50);
        assertThat(ledger(owner)).isEqualTo(done.path("spentCredits").asLong());
    }

    /** {@link #SCRIPT} with a card of four seconds, over which the narrator speaks, as the third of five scenes. */
    private static String scriptWithACard() {
        ObjectNode script = (ObjectNode) JSON.readTree(SCRIPT);
        ObjectNode card = ((ArrayNode) script.path("scenes")).insertObject(2).put("place", "yard").put("seconds", 4)
                .put("time", "night").put("summary", "Đêm xuống").put("picture", "A dark empty yard")
                .put("motion", "").put("cardText", " {Nửa đêm} 🌅 hôm ấy");
        card.putArray("cast");
        card.putArray("lines").addObject().put("speaker", "narrator").put("text", "Đêm đã khuya lắm rồi.");
        return script.toString();
    }

    @Test
    void aWrittenCardIsDrawnAndJoinedWithItsWordsAndNeverShot() throws Exception {
        when(llm.generateJson(any(LlmSlotRequest.class)))
                .thenReturn(new LlmJsonResult.Answered(scriptWithACard(), "fake", 1, 1));
        UserView owner = fundedMember("film-card", 100_000);
        String token = loginAs(owner);
        long highest = read(get("/api/v1/films/estimate", token, String.class)).path("highestCredits").asLong();

        JsonNode board = work(token, create(token, Map.of("requestKey", "card", "story", "Bà làm đèn cho Na.",
                "ceilingCredits", highest)), film -> offers(film, "SHOOT"));
        String id = board.path("id").asString();

        // Two sheets, two places, five pictures and five lines.
        assertThat(board.path("progress").path("storyboardDone").asInt()).isEqualTo(14);
        assertThat(board.path("progress").path("clipsTotal").asInt()).isEqualTo(4);
        assertThat(board.path("spentCredits").asLong()).isPositive().isLessThanOrEqualTo(highest);
        assertThat(board.path("scenes").get(2).path("cardText").asString()).isEqualTo("Nửa đêm hôm ấy");
        assertThat(board.path("scenes").get(2).path("characterIds").size()).isZero();
        assertThat(board.path("scenes").get(1).path("cardText").isString()).isFalse();
        assertThat(ledger(owner)).isEqualTo(board.path("spentCredits").asLong());

        assertThat(post("/api/v1/films/" + id + "/shoot", token,
                Map.of("credits", board.path("shootCredits").asLong()), String.class).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
        JsonNode done = work(token, id, film -> "DONE".equals(film.path("status").asString()));

        assertThat(done.path("seconds").asInt()).isEqualTo(27);
        assertThat(done.path("progress").path("clipsDone").asInt()).isEqualTo(4);
        assertThat(runsLike(owner, "film:%:CLIP:%")).isEqualTo(4);
        assertThat(runsLike(owner, "film:%:PICTURE:%")).isEqualTo(5);
        assertThat(done.path("spentCredits").asLong()).isEqualTo(
                board.path("spentCredits").asLong() + board.path("shootCredits").asLong());
        assertThat(ledger(owner)).isEqualTo(done.path("spentCredits").asLong());

        JsonNode join = job("concat_video");
        assertThat(join.path("params").path("clipSeconds")).extracting(JsonNode::asInt)
                .containsExactly(6, 5, 4, 4, 8);
        assertThat(join.path("params").path("cards")).singleElement().satisfies(card -> {
            assertThat(card.path("clip").asInt()).isEqualTo(3);
            assertThat(card.path("text").asString()).isEqualTo("Nửa đêm hôm ấy");
        });
        assertThat(join.path("inputs")).extracting(input -> input.path("key").asString())
                .containsExactly("clip_1", "clip_2", "clip_3", "clip_4", "clip_5");
        assertThat(job("timeline_audio").path("params").path("clips").size()).isEqualTo(5);
    }

    /** Writes {@code words} on the scene with this index. */
    private ResponseEntity<String> writeCard(String token, String language, JsonNode film, int scene, String words) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.set(HttpHeaders.ACCEPT_LANGUAGE, language);
        return restTemplate.exchange("/api/v1/films/" + film.path("id").asString() + "/scenes/"
                + film.path("scenes").get(scene).path("id").asString() + "/card", HttpMethod.PUT,
                new HttpEntity<>(Map.of("text", words), headers), String.class);
    }

    @Test
    void theMembersWordsForACardAreFreeReachTheFilmAndAreClosedOnceTheShootBegan() throws Exception {
        when(llm.generateJson(any(LlmSlotRequest.class)))
                .thenReturn(new LlmJsonResult.Answered(scriptWithACard(), "fake", 1, 1));
        UserView owner = fundedMember("film-card-words", 100_000);
        String token = loginAs(owner);
        JsonNode board = storyboard(token);
        assertThat(board.path("scenes")).extracting(scene -> scene.path("cardTextOpen").asBoolean())
                .containsExactly(false, false, true, false, false);

        String stranger = loginAs(newUser("film-card-stranger"));
        assertThat(writeCard(stranger, "vi", board, 2, "Sáng hôm sau").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(writeCard(token, "vi", board, 1, "Sáng hôm sau").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        ResponseEntity<String> refused = writeCard(token, "vi", board, 2, "Sông\nnúi");
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        JsonNode problem = JSON.readTree(refused.getBody());
        assertThat(problem.path("code").asString()).isEqualTo("FILM_CARD_TEXT");
        assertThat(problem.path("detail").asString()).contains("một dòng").doesNotContain("núi");
        assertThat(JSON.readTree(writeCard(token, "en", board, 2, "ế".repeat(61)).getBody()).path("detail")
                .asString()).contains("60 characters");

        JsonNode saved = read(writeCard(token, "vi", board, 2, " {Sáng} hôm sau 🌅"));
        assertThat(saved.path("scenes").get(2).path("cardText").asString()).isEqualTo("Sáng hôm sau");
        assertThat(saved.path("scenes").get(2).path("picture").path("behind").asBoolean()).isFalse();
        assertThat(offers(saved, "SHOOT")).isTrue();
        assertThat(saved.path("shootCredits").asLong()).isEqualTo(board.path("shootCredits").asLong());
        assertThat(saved.path("spentCredits").asLong()).isEqualTo(board.path("spentCredits").asLong());
        assertThat(ledger(owner)).isEqualTo(board.path("spentCredits").asLong());
        assertThat(runsLike(owner, "film:%:PICTURE:%")).isEqualTo(5);

        String id = board.path("id").asString();
        assertThat(post("/api/v1/films/" + id + "/shoot", token,
                Map.of("credits", saved.path("shootCredits").asLong()), String.class).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
        assertThat(writeCard(token, "vi", board, 2, "Ba năm sau").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        work(token, id, film -> "DONE".equals(film.path("status").asString()));

        assertThat(job("concat_video").path("params").path("cards")).singleElement()
                .satisfies(card -> assertThat(card.path("text").asString()).isEqualTo("Sáng hôm sau"));
    }

    @Test
    void anUprightFilmReachesItsCutAtThePriceOfAWideOne() throws Exception {
        when(images.generate(anyString(), any())).thenAnswer(call -> {
            boolean upright = "9:16".equals(call.<ImageRequest>getArgument(1).aspectRatio());
            return new ImageOutcome.Generated(List.of(
                    new GeneratedImage(upright ? picture(768, 1344) : picture(), "image/png")));
        });
        UserView owner = fundedMember("film-upright", 100_000);
        String token = loginAs(owner);
        JsonNode wide = storyboard(token);
        JsonNode board = work(token, create(token, Map.of("requestKey", "upright", "story", "Bà làm đèn cho Na.",
                "style", "live", "frame", "9:16", "ceilingCredits", 100_000)), film -> offers(film, "SHOOT"));
        assertThat(board.path("frame").asString()).isEqualTo("9:16");
        assertThat(board.path("shootCredits").asLong()).isEqualTo(wide.path("shootCredits").asLong());
        assertThat(board.path("spentCredits").asLong()).isEqualTo(wide.path("spentCredits").asLong());
        String id = board.path("id").asString();

        assertThat(post("/api/v1/films/" + id + "/shoot", token,
                Map.of("credits", board.path("shootCredits").asLong()), String.class).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
        work(token, id, film -> "DONE".equals(film.path("status").asString()));

        assertThat(job("generate_video").path("params").path("payload").path("aspectRatio").asString())
                .isEqualTo("9:16");
        assertThat(job("concat_video").path("params").path("aspectRatio").asString()).isEqualTo("9:16");
        assertThat(job("caption_burn").path("params").path("style").path("maxSyllablesPerLine").asInt())
                .isEqualTo(5);
    }

    @Test
    void withoutAnAgreedPriceNothingIsChargedUntilTheStoryboardPress() throws Exception {
        UserView owner = fundedMember("film-no-ceiling", 100_000);
        String token = loginAs(owner);
        String id = create(token, Map.of("requestKey", "k", "story", "Bà làm đèn cho Na."));

        JsonNode waiting = work(token, id, film -> offers(film, "STORYBOARD"));
        assertThat(runsLike(owner, "film:%")).isZero();
        long price = waiting.path("storyboardCredits").asLong();

        assertThat(post("/api/v1/films/" + id + "/storyboard", token, Map.of("credits", price + 1), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(post("/api/v1/films/" + id + "/storyboard", token, Map.of("credits", price), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode storyboard = work(token, id, film -> offers(film, "SHOOT"));
        assertThat(storyboard.path("spentCredits").asLong()).isEqualTo(price);
    }

    @Test
    void twoPressesAtTheSameMomentStartOneShoot() throws Exception {
        UserView owner = fundedMember("film-two-presses", 100_000);
        String token = loginAs(owner);
        String id = create(token, Map.of("requestKey", "k", "story", "Bà làm đèn cho Na.",
                "ceilingCredits", 100_000));
        long shoot = work(token, id, film -> offers(film, "SHOOT")).path("shootCredits").asLong();

        CountDownLatch together = new CountDownLatch(2);
        List<CompletableFuture<HttpStatusCode>> presses = IntStream.range(0, 2)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> {
                    together.countDown();
                    try {
                        together.await();
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                    return post("/api/v1/films/" + id + "/shoot", token, Map.of("credits", shoot), String.class)
                            .getStatusCode();
                }))
                .toList();
        assertThat(presses).extracting(CompletableFuture::join)
                .containsExactly(HttpStatus.ACCEPTED, HttpStatus.ACCEPTED);
        JsonNode done = work(token, id, film -> "DONE".equals(film.path("status").asString()));

        assertThat(runsLike(owner, "film:%:CLIP:%")).isEqualTo(SECONDS.size());
        assertThat(ledger(owner)).isEqualTo(done.path("spentCredits").asLong());
    }

    @Autowired
    private TrashItemActions trash;

    @Test
    void aFilmDeletedMidShootPaysOnlyWhatRanAndStartsNothingByItselfAfterARestore() throws Exception {
        when(llm.generateJson(any(com.flowcortex.llm.api.LlmSlotRequest.class)))
                .thenReturn(new LlmJsonResult.Answered(sevenScenes(), "fake", 1, 1));
        UserView owner = fundedMember("film-deleted", 100_000);
        String token = loginAs(owner);
        String id = create(token, Map.of("requestKey", "k", "story", "Bà làm đèn cho Na.",
                "ceilingCredits", 100_000));
        UUID filmId = UUID.fromString(id);
        JsonNode board = work(token, id, film -> offers(film, "SHOOT"));
        long shoot = board.path("shootCredits").asLong();
        holdClips = true;
        assertThat(post("/api/v1/films/" + id + "/shoot", token, Map.of("credits", shoot), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        workUntil(() -> held.size() == 6 && count("SELECT count(*) FROM film_take t JOIN film f ON f.id = t.film_id "
                + "WHERE f.owner_id = ? AND t.item_kind = 'clip' AND t.status = 'running'", owner.id()) == 6);
        String stranger = loginAs(newUser("film-deleted-stranger"));
        assertThat(call(HttpMethod.DELETE, "/api/v1/films/" + id, stranger, null)).isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(call(HttpMethod.DELETE, "/api/v1/films/" + id, token, null)).isEqualTo(HttpStatus.NO_CONTENT);

        assertEveryRouteIsNotFound(token, board, shoot);
        ItemRef trashed = new ItemRef("film", id);
        assertThat(trash.purge(owner.id(), trashed).status()).isEqualTo(TrashItemActions.Status.BLOCKED);
        holdClips = false;
        for (JsonNode job : held) {
            answer(job);
        }
        workUntil(() -> count("SELECT count(*) FROM film WHERE owner_id = ? AND moving", owner.id()) == 0);
        assertThat(runsLike(owner, "film:%:CLIP:%")).isEqualTo(6);

        assertThat(trash.restore(owner.id(), trashed).status()).isEqualTo(TrashItemActions.Status.SUCCEEDED);
        ClusterJob sweep = jobs.stream().filter(job -> job.name().equals("film.drive")).findFirst().orElseThrow();
        for (int pass = 0; pass < 3; pass++) {
            sweep.run();
        }
        JsonNode back = read(get("/api/v1/films/" + id, token, String.class));
        assertThat(offers(back, "RESUME")).isTrue();
        assertThat(back.path("progress").path("clipsDone").asInt()).isEqualTo(6);
        assertThat(runsLike(owner, "film:%:CLIP:%")).isEqualTo(6);
        assertThat(runsLike(owner, "film:%:TRACK:%")).isZero();
        assertThat(ledger(owner)).isEqualTo(back.path("spentCredits").asLong());

        assertThat(post("/api/v1/films/" + id + "/resume", token,
                Map.of("credits", back.path("shootCredits").asLong()), String.class).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
        JsonNode done = work(token, id, film -> "DONE".equals(film.path("status").asString()));
        assertThat(runsLike(owner, "film:%:CLIP:%")).isEqualTo(7);
        assertThat(ledger(owner)).isEqualTo(done.path("spentCredits").asLong());

        assertThat(call(HttpMethod.DELETE, "/api/v1/films/" + id, token, null)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(trash.purge(owner.id(), trashed).status()).isEqualTo(TrashItemActions.Status.SUCCEEDED);
        assertThat(store.read(filmId)).isEmpty();
        assertThat(ledger(owner)).isEqualTo(done.path("spentCredits").asLong());
    }

    private void assertEveryRouteIsNotFound(String token, JsonNode film, long credits) {
        String root = "/api/v1/films/" + film.path("id").asString();
        JsonNode scene = film.path("scenes").get(0);
        String picture = scene.path("id").asString();
        assertThat(call(HttpMethod.GET, root, token, null)).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.DELETE, root, token, null)).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PATCH, root, token, Map.of("title", "Tên"))).isEqualTo(HttpStatus.NOT_FOUND);
        Map<String, Object> presses = Map.of(
                "/storyboard", Map.of("credits", credits),
                "/shoot", Map.of("credits", credits),
                "/resume", Map.of("credits", credits),
                "/rebuild", Map.of("after", 4, "credits", credits),
                "/checks", Map.of(),
                "/assistant", Map.of("question", "Phim gì?"),
                "/scenes/reshoot", Map.of("scenes", List.of(Map.of("sceneId", picture, "after", 1)), "credits",
                        credits),
                "/items/" + picture + "/redo", Map.of("kind", "PICTURE", "after", 1, "credits", credits),
                "/scenes/" + picture + "/change", Map.of("change", "Áo đỏ", "after", 1, "credits", credits),
                "/looks", Map.of("change", "Áo đỏ", "credits", credits));
        presses.forEach((path, body) -> assertThat(call(HttpMethod.POST, root + path, token, body)).as(path)
                .isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(call(HttpMethod.PUT, root + "/lines/" + scene.path("lines").get(0).path("id").asString(), token,
                Map.of("words", "Lời khác", "after", 1, "credits", credits))).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PUT, root + "/speakers/narrator/voice", token,
                Map.of("voice", "v2", "credits", credits))).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PUT, root + "/scenes/" + picture + "/take", token,
                Map.of("takeId", UUID.randomUUID()))).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PUT, root + "/scenes/" + picture + "/card", token, Map.of("text", "Nửa đêm")))
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    private HttpStatusCode call(HttpMethod method, String path, String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), String.class).getStatusCode();
    }

    @Test
    void anotherMemberWatchesASampleAndCanPressNothingOnIt() throws Exception {
        UserView owner = fundedMember("film-sample", 100_000);
        String token = loginAs(owner);
        JsonNode board = storyboard(token);
        String id = board.path("id").asString();
        UUID filmId = UUID.fromString(id);
        assertThat(post("/api/v1/films/" + id + "/shoot", token,
                Map.of("credits", board.path("shootCredits").asLong()), String.class).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
        work(token, id, film -> "DONE".equals(film.path("status").asString()));
        String viewer = loginAs(userService.createUser(owner.id(), uniqueEmail("film-sample-viewer"), "password123",
                "Viewer", "MEMBER"));
        String mark = "/api/v1/admin/films/" + id + "/sample";
        assertThat(call(HttpMethod.PUT, mark, viewer, null)).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.DELETE, mark, viewer, null)).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.PUT, mark, token, null)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(jdbc.queryForList("SELECT resource_id FROM admin_audit_event WHERE actor_user_id = ? "
                + "AND action = 'film_sample.mark' AND status = 'success'", String.class, owner.id()))
                .containsExactly(id);
        String row = jdbc.queryForObject("SELECT film::text FROM film WHERE id = ?", String.class, filmId);

        for (int read = 0; read < 10; read++) {
            assertThat(get("/api/v1/films/samples/" + id, viewer, String.class).getStatusCode())
                    .isEqualTo(HttpStatus.OK);
        }
        String body = get("/api/v1/films/samples/" + id, viewer, String.class).getBody();

        assertThat(body).doesNotContainIgnoringCase("credit")
                .doesNotContain("\"note\"", "\"offers\"", "\"downloadUrl\"", "\"ownerId\"", "attachment");
        assertThat(jdbc.queryForObject("SELECT film::text FROM film WHERE id = ?", String.class, filmId))
                .isEqualTo(row);
        assertThat(read(get("/api/v1/films/samples", viewer, String.class)).path("samples"))
                .extracting(sample -> sample.path("id").asString()).contains(id);
        assertThat(get("/api/v1/films/" + id, viewer, String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(read(get("/api/v1/films", viewer, String.class)).path("films")).isEmpty();
        assertThat(read(get("/api/v1/films", token, String.class)).path("films"))
                .extracting(film -> film.path("id").asString()).containsExactly(id);
        assertThat(post("/api/v1/films/" + id + "/resume", viewer, Map.of("credits", 1), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        String root = "/api/v1/films/" + id;
        for (String refused : List.of(" ", "Hai\ndòng", "a".repeat(121))) {
            assertThat(call(HttpMethod.PATCH, root, token, Map.of("title", refused)))
                    .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        }
        assertThat(call(HttpMethod.PATCH, root, token, Map.of("title", "Tên khác"))).isEqualTo(HttpStatus.OK);
        assertThat(read(get(root, token, String.class)).path("title").asString()).isEqualTo("Tên khác");
        assertThat(read(get("/api/v1/films/samples/" + id, viewer, String.class)).path("name").asString())
                .isEqualTo("Chiếc đèn lồng của bà");

        assertThat(call(HttpMethod.DELETE, root, token, null)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(read(get("/api/v1/films", token, String.class)).path("films")).isEmpty();
        assertThat(get("/api/v1/films/samples/" + id, viewer, String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.DELETE, mark, token, null)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(trash.restore(owner.id(), new ItemRef("film", id)).status())
                .isEqualTo(TrashItemActions.Status.SUCCEEDED);
        assertThat(get("/api/v1/films/samples/" + id, viewer, String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    /** The script with three more scenes: one more clip than a film makes at once. */
    private static String sevenScenes() {
        String scene = ",{\"place\":\"yard\",\"seconds\":4,\"time\":\"night\",\"summary\":\"Thêm\","
                + "\"picture\":\"A frame\",\"motion\":\"Slowly\",\"cast\":[\"girl\"],\"lines\":[]}";
        String script = SCRIPT.strip();
        return script.substring(0, script.length() - 2) + scene.repeat(3) + "]}";
    }

    @Test
    void aRestartInTheMiddleOfSixClipsLosesNoneAndPaysNoneTwice() throws Exception {
        when(llm.generateJson(any(com.flowcortex.llm.api.LlmSlotRequest.class)))
                .thenReturn(new LlmJsonResult.Answered(sevenScenes(), "fake", 1, 1));
        UserView owner = fundedMember("film-killed", 100_000);
        String token = loginAs(owner);
        String id = create(token, Map.of("requestKey", "k", "story", "Bà làm đèn cho Na.",
                "ceilingCredits", 100_000));
        UUID filmId = UUID.fromString(id);
        long shoot = work(token, id, film -> offers(film, "SHOOT")).path("shootCredits").asLong();
        String clips = "SELECT count(*) FROM film_take t JOIN film f ON f.id = t.film_id "
                + "WHERE f.owner_id = ? AND t.item_kind = 'clip' AND t.run_id IS NOT NULL AND t.status = ";

        // The server stops right after the start is stored: only the sweep is left to carry it out.
        holdClips = true;
        assertThat(store.markShootStarted(owner.id(), filmId, shoot,
                store.find(filmId).orElseThrow().updatedAt(), Instant.now())).isTrue();
        workUntil(() -> held.size() == 6 && count(clips + "'running'", owner.id()) == 6);
        holdClips = false;
        answer(held.removeFirst());
        answer(held.removeFirst());
        holdClips = true;
        workUntil(() -> held.size() == 5 && count(clips + "'succeeded'", owner.id()) == 2);

        // It stops again between a run's start and the write of its number, and one clip is given up as silent.
        JsonNode lost = held.removeFirst();
        JsonNode silent = held.removeFirst();
        assertThat(jdbc.update("UPDATE film_take SET run_id = NULL, status = 'starting' WHERE film_id = ? "
                + "AND run_id = ?", filmId, UUID.fromString(lost.path("runId").asString()))).isEqualTo(1);
        // Its worker took the job and was never heard again: the engine's own pass closes the step and refunds it.
        String silentStep = silent.path("jobId").asString();
        Instant now = Instant.now();
        assertThat(jdbc.update("UPDATE run_step SET picked_up_at = ?, lease_until = ?, run_deadline = ? "
                + "WHERE id = ?", Timestamp.from(now.minusSeconds(200)), Timestamp.from(now.minusSeconds(1)),
                Timestamp.from(now.plusSeconds(600)), UUID.fromString(silentStep))).isEqualTo(1);
        stepCloser.reap();
        assertThat(jdbc.queryForObject("SELECT error_code FROM run_step WHERE id = ?", String.class,
                UUID.fromString(silentStep))).isEqualTo("lease_expired");
        holdClips = false;
        answer(lost);
        for (JsonNode job : held) {
            answer(job);
        }
        JsonNode stopped = work(token, id, film -> offers(film, "RESUME"));

        assertThat(stopped.path("progress").path("clipsDone").asInt()).isEqualTo(6);
        List<JsonNode> offered = new ArrayList<>();
        stopped.path("scenes").forEach(scene -> {
            if (scene.path("clip").path("retryCredits").isNumber()) {
                offered.add(scene);
            }
        });
        assertThat(offered).singleElement()
                .satisfies(scene -> assertThat(scene.path("clip").path("state").asString()).isEqualTo("FAILED"));
        assertThat(runsLike(owner, "film:%:CLIP:%")).isEqualTo(7);
        assertThat(ledger(owner)).isEqualTo(stopped.path("spentCredits").asLong());
        assertThat(count("SELECT count(*) FROM film_take t JOIN film f ON f.id = t.film_id WHERE f.owner_id = ? "
                + "AND t.status IN ('starting', 'running')", owner.id())).isZero();

        assertThat(reshoot(token, stopped, offered.getFirst(), null)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode done = work(token, id, film -> "DONE".equals(film.path("status").asString()));

        assertThat(runsLike(owner, "film:%:CLIP:%")).isEqualTo(8);
        assertThat(ledger(owner)).isEqualTo(done.path("spentCredits").asLong());
        assertThat(jdbc.queryForObject("SELECT shoot_agreed_credits FROM film WHERE id = ?", Long.class, filmId))
                .isEqualTo(shoot);
    }

    @Test
    void creditsSpentElsewhereMidWayKeepTheClipsMadeAndTheShootGoesOnAfterATopUp() throws Exception {
        UserView owner = fundedMember("film-ran-out", 100_000);
        String token = loginAs(owner);
        String id = create(token, Map.of("requestKey", "k", "story", "Bà làm đèn cho Na.",
                "ceilingCredits", 100_000));
        JsonNode storyboard = work(token, id, film -> offers(film, "SHOOT"));
        long shoot = storyboard.path("shootCredits").asLong();
        long clip = storyboard.path("shootClipCredits").asLong() / SECONDS.size();

        // The shoot is accepted and, before its clips start, all but two clips' worth is spent elsewhere. Stored as
        // the press stores it, so that no start runs ahead of the change of the wallet.
        jdbc.update("UPDATE credit_wallet SET balance = ? WHERE user_id = ?", 2 * clip, owner.id());
        assertThat(store.markShootStarted(owner.id(), UUID.fromString(id), shoot,
                store.find(UUID.fromString(id)).orElseThrow().updatedAt(), Instant.now())).isTrue();
        JsonNode stopped = work(token, id, film -> offers(film, "RESUME"));

        assertThat(stopped.path("status").asString()).isEqualTo("STORYBOARD");
        assertThat(stopped.path("failureCode").asString()).isEqualTo("insufficient_credits");
        assertThat(stopped.path("progress").path("clipsDone").asInt()).isEqualTo(2);
        assertThat(ledger(owner)).isEqualTo(stopped.path("spentCredits").asLong());
        assertThat(jdbc.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = ?", Long.class,
                owner.id())).isZero();

        jdbc.update("UPDATE credit_wallet SET balance = 100000 WHERE user_id = ?", owner.id());
        assertThat(post("/api/v1/films/" + id + "/resume", token,
                Map.of("credits", stopped.path("shootCredits").asLong()), String.class).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
        JsonNode done = work(token, id, film -> "DONE".equals(film.path("status").asString()));

        assertThat(ledger(owner)).isEqualTo(done.path("spentCredits").asLong());
        assertThat(count("SELECT count(*) FROM film_take t JOIN film f ON f.id = t.film_id WHERE f.owner_id = ? "
                + "AND t.item_kind = 'clip' AND t.status = 'succeeded'", owner.id())).isEqualTo(SECONDS.size());
        assertThat(count("SELECT count(*) FROM film_take t JOIN film f ON f.id = t.film_id WHERE f.owner_id = ? "
                + "AND t.item_kind = 'clip' AND t.status = 'failed' AND t.credits > 0", owner.id())).isZero();
    }

    @Test
    void aScenePictureNoClipCanOpenOnIsNotPaidFor() throws Exception {
        UserView owner = fundedMember("film-unfit", 100_000);
        String token = loginAs(owner);
        when(images.generate(anyString(), any())).thenAnswer(call -> {
            ImageRequest asked = call.getArgument(1);
            // Only a scene picture is drawn from reference pictures; every one comes out upright, its repeat too.
            boolean unfit = !asked.referenceImages().isEmpty();
            return new ImageOutcome.Generated(
                    List.of(new GeneratedImage(unfit ? ImageFixtures.png(36, 64) : picture(), "image/png")));
        });
        String id = create(token, Map.of("requestKey", "k", "story", "Bà làm đèn cho Na.",
                "ceilingCredits", 100_000));

        JsonNode stopped = work(token, id, film -> offers(film, "RESUME"));

        assertThat(stopped.path("failureCode").asString()).isEqualTo("picture_unfit");
        assertThat(ledger(owner)).isEqualTo(stopped.path("spentCredits").asLong());
        assertThat(count("SELECT COALESCE(SUM(CASE WHEN l.kind = 'debit' THEN l.amount ELSE -l.amount END), 0) "
                + "FROM credit_ledger l JOIN film_take t ON t.run_id = l.run_id JOIN film f ON f.id = t.film_id "
                + "WHERE f.owner_id = ? AND t.failure_code = 'picture_unfit'", owner.id())).isZero();
        assertThat(count("SELECT count(*) FROM credit_ledger l JOIN film_take t ON t.run_id = l.run_id "
                + "JOIN film f ON f.id = t.film_id WHERE f.owner_id = ? AND t.failure_code = 'picture_unfit' "
                + "AND l.kind <> 'debit'", owner.id())).isEqualTo(2L * SECONDS.size());
    }

    /** A film whose storyboard is made and waits for its shoot. */
    private JsonNode storyboard(String token) throws Exception {
        String id = create(token, Map.of("requestKey", "k", "story", "Bà làm đèn cho Na.",
                "ceilingCredits", 100_000));
        return work(token, id, film -> offers(film, "SHOOT"));
    }

    private HttpStatusCode redo(String token, JsonNode film, JsonNode scene, String note) {
        return post("/api/v1/films/" + film.path("id").asString() + "/items/" + scene.path("id").asString() + "/redo",
                token, Map.of("kind", "PICTURE", "note", note, "after", scene.path("picture").path("tries").asInt(),
                        "credits", scene.path("picture").path("retryCredits").asLong()), String.class)
                .getStatusCode();
    }

    /** Whether the shoot is offered again and the picture of each scene has had {@code tries} tries. */
    private static boolean redrawn(JsonNode film, int... tries) {
        return offers(film, "SHOOT") && IntStream.range(0, tries.length)
                .allMatch(i -> film.path("scenes").get(i).path("picture").path("tries").asInt() == tries[i]);
    }

    @Test
    void aPictureDrawnAgainWithANoteIsOneRunAndOneChargeAndTheShootOpensAfterIt() throws Exception {
        UserView owner = fundedMember("film-redraw", 100_000);
        String token = loginAs(owner);
        JsonNode board = storyboard(token);
        String id = board.path("id").asString();
        JsonNode scene = board.path("scenes").get(0);

        assertThat(redo(token, board, scene, "add a moon")).isEqualTo(HttpStatus.ACCEPTED);
        // The same press again, as after a lost answer.
        assertThat(redo(token, board, scene, "add a moon")).isEqualTo(HttpStatus.CONFLICT);
        JsonNode drawn = work(token, id, film -> redrawn(film, 2));

        assertThat(runsLike(owner, "film:%:PICTURE:%")).isEqualTo(SECONDS.size() + 1);
        assertThat(drawn.path("scenes").get(0).path("picture").path("url").asString())
                .isNotEqualTo(scene.path("picture").path("url").asString());
        assertThat(drawn.path("scenes").get(0).path("picture").path("note").asString()).isEqualTo("add a moon");
        assertThat(ledger(owner)).isEqualTo(drawn.path("spentCredits").asLong());

        assertThat(post("/api/v1/films/" + id + "/shoot", token,
                Map.of("credits", drawn.path("shootCredits").asLong()), String.class).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
        work(token, id, film -> "DONE".equals(film.path("status").asString()));
    }

    @Test
    void aRedrawThatFailsKeepsTheEarlierPictureAndIsGivenBack() throws Exception {
        UserView owner = fundedMember("film-redraw-failed", 100_000);
        String token = loginAs(owner);
        JsonNode board = storyboard(token);
        String id = board.path("id").asString();
        JsonNode scene = board.path("scenes").get(0);
        when(images.generate(anyString(), any())).thenReturn(new ImageOutcome.Generated(
                List.of(new GeneratedImage(ImageFixtures.png(36, 64), "image/png"))));

        assertThat(redo(token, board, scene, "")).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode drawn = work(token, id, film -> redrawn(film, 2));

        JsonNode picture = drawn.path("scenes").get(0).path("picture");
        assertThat(picture.path("state").asString()).isEqualTo("DONE");
        assertThat(picture.path("failureCode").asString()).isEqualTo("picture_unfit");
        assertThat(ledger(owner)).isEqualTo(drawn.path("spentCredits").asLong())
                .isEqualTo(board.path("spentCredits").asLong());
    }

    @Test
    void twoPicturesAskedForAtTheSameMomentAreBothDrawnAndChargedOnce() throws Exception {
        UserView owner = fundedMember("film-two-redraws", 100_000);
        String token = loginAs(owner);
        JsonNode board = storyboard(token);

        CountDownLatch together = new CountDownLatch(2);
        List<CompletableFuture<HttpStatusCode>> presses = IntStream.range(0, 2)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> {
                    together.countDown();
                    try {
                        together.await();
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                    return redo(token, board, board.path("scenes").get(i), "");
                }))
                .toList();
        assertThat(presses).extracting(CompletableFuture::join)
                .containsExactly(HttpStatus.ACCEPTED, HttpStatus.ACCEPTED);
        JsonNode drawn = work(token, board.path("id").asString(), film -> redrawn(film, 2, 2));

        assertThat(runsLike(owner, "film:%:PICTURE:%")).isEqualTo(SECONDS.size() + 2);
        assertThat(ledger(owner)).isEqualTo(drawn.path("spentCredits").asLong());
    }

    @Test
    void aRewrittenLineIsReadAloneWithItsNewWords() throws Exception {
        UserView owner = fundedMember("film-rewrite", 100_000);
        String token = loginAs(owner);
        JsonNode board = storyboard(token);
        String id = board.path("id").asString();
        JsonNode line = board.path("scenes").get(0).path("lines").get(0);
        received.clear();
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        assertThat(restTemplate.exchange("/api/v1/films/" + id + "/lines/" + line.path("id").asString(),
                HttpMethod.PUT, new HttpEntity<>(Map.of("words", "Bé Na đợi bà.", "after",
                        line.path("sound").path("tries").asInt(), "credits",
                        line.path("sound").path("retryCredits").asLong()), headers), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode read = work(token, id, film -> offers(film, "SHOOT")
                && film.path("scenes").get(0).path("lines").get(0).path("sound").path("tries").asInt() == 2);

        assertThat(received).extracting(job -> job.path("params").path("payload").path("script").asString())
                .containsExactly("Bé Na đợi bà.");
        assertThat(read.path("scenes").get(0).path("lines").get(0).path("words").asString())
                .isEqualTo("Bé Na đợi bà.");
        assertThat(jdbc.queryForObject("SELECT manner FROM film_line WHERE id = ?", String.class,
                UUID.fromString(line.path("id").asString()))).isEqualTo("warm");
        assertThat(ledger(owner)).isEqualTo(read.path("spentCredits").asLong());
    }

    /** The {@code check} of every line in film order, "" for a line that says nothing. */
    private static List<String> checks(JsonNode film) {
        List<String> checks = new ArrayList<>();
        film.path("scenes").forEach(scene -> scene.path("lines")
                .forEach(line -> checks.add(line.path("check").asString(""))));
        return checks;
    }

    private long hearingLedgerRows(UserView owner) {
        return count("SELECT count(*) FROM credit_ledger l JOIN workflow_run r ON r.id = l.run_id "
                + "WHERE r.owner_id = ? AND r.request_key LIKE 'film:%:HEARING:%'", owner.id());
    }

    @Test
    void everyLineIsHeardOnceForNothingAndABadOneIsOnlyMarkedUntilItIsReadAgain() throws Exception {
        UserView owner = fundedMember("film-heard", 100_000);
        String token = loginAs(owner);
        failHearingOf = owner.id();
        heardToo = " xin mời";
        String id = storyboard(token).path("id").asString();

        JsonNode board = work(token, id, film -> !checks(film).contains("HEARING") && !checks(film).contains(""));

        assertThat(checks(board)).containsExactlyInAnyOrder("UNKNOWN", "BAD", "BAD", "BAD");
        assertThat(offers(board, "SHOOT")).isTrue();
        assertThat(runsLike(owner, "film:%:HEARING:%")).isEqualTo(4);
        assertThat(hearingLedgerRows(owner)).isZero();
        assertThat(ledger(owner)).isEqualTo(board.path("spentCredits").asLong());
        assertThat(runsLike(owner, "film:%:LINE:%")).as("nothing is read again by itself").isEqualTo(4);

        heardToo = "";
        JsonNode line = firstLine(board);
        long price = line.path("sound").path("retryCredits").asLong();
        assertThat(call(HttpMethod.POST, "/api/v1/films/" + id + "/items/" + line.path("id").asString() + "/redo",
                token, Map.of("kind", "LINE", "after", 1, "credits", price))).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode pressed = read(get("/api/v1/films/" + id, token, String.class));
        assertThat(checks(pressed).getFirst()).as("no worker has read it yet").isEmpty();
        JsonNode read = work(token, id, film -> "GOOD".equals(checks(film).getFirst()));

        assertThat(checks(read).subList(1, 4)).isEqualTo(checks(board).subList(1, 4));
        assertThat(runsLike(owner, "film:%:HEARING:%")).isEqualTo(5);
        assertThat(read.path("spentCredits").asLong()).isEqualTo(board.path("spentCredits").asLong() + price);
        assertThat(hearingLedgerRows(owner)).isZero();
        assertThat(ledger(owner)).isEqualTo(read.path("spentCredits").asLong());
    }

    @Test
    void hearingsNobodyAnswersHoldNothingAndEndAfterTenMinutes() throws Exception {
        UserView owner = fundedMember("film-unheard", 100_000);
        String token = loginAs(owner);
        answerHearings = false;

        JsonNode done = shot(token, storyboard(token));

        assertThat(checks(done)).contains("HEARING").doesNotContain("GOOD", "BAD", "UNKNOWN");
        assertThat(runsLike(owner, "film:%:HEARING:%")).as("no more than three at once").isEqualTo(3);
        assertThat(ledger(owner)).isEqualTo(done.path("spentCredits").asLong());

        UUID filmId = UUID.fromString(done.path("id").asString());
        jdbc.update("UPDATE film_line_hearing SET started_at = started_at - interval '11 minutes' WHERE film_id = ?",
                filmId);
        jdbc.update("UPDATE film_take SET finished_at = finished_at - interval '11 minutes' WHERE film_id = ? "
                + "AND item_kind = 'line'", filmId);
        assertThat(checks(read(get("/api/v1/films/" + filmId, token, String.class))))
                .as("also before a pass has ended them, and the one that waited")
                .hasSize(4).containsOnly("UNKNOWN");
        workUntil(() -> count("SELECT count(*) FROM film_line_hearing h JOIN film f ON f.id = h.film_id "
                + "WHERE f.owner_id = ? AND h.ended_at IS NULL", owner.id()) == 0);
        JsonNode given = read(get("/api/v1/films/" + filmId, token, String.class));

        assertThat(checks(given)).hasSize(4).containsOnly("UNKNOWN");
        assertThat(runsLike(owner, "film:%:HEARING:%")).as("no second round").isEqualTo(3);
        assertThat(upToDate(given)).isTrue();
        assertThat(playedFile(given)).isEqualTo(playedFile(done));
        assertThat(given.path("spentCredits")).isEqualTo(done.path("spentCredits"));
    }

    @Test
    void creditsForOneOfTwoLinesMakeOneNewSoundAndLeaveTheShootOffered() throws Exception {
        UserView owner = fundedMember("film-half-voice", 100_000);
        String token = loginAs(owner);
        JsonNode board = storyboard(token);
        String id = board.path("id").asString();
        UUID filmId = UUID.fromString(id);
        Film.Content content = store.read(filmId).orElseThrow();
        JsonNode told = board.path("scenes").get(0).path("lines").get(0);
        long price = told.path("sound").path("retryCredits").asLong();
        assertThat(price).isPositive();
        String voice = StreamSupport.stream(board.path("voices").spliterator(), false)
                .map(it -> it.path("id").asString())
                .filter(it -> !it.equals(told.path("voice").asString()))
                .findFirst().orElseThrow();

        // Stored as the press stores it, and before it the wallet, so that no start runs ahead of the change.
        jdbc.update("UPDATE credit_wallet SET balance = ? WHERE user_id = ?", price, owner.id());
        List<FilmStore.Wish> wishes = content.lines().stream()
                .filter(line -> line.speakerId() == null)
                .map(line -> new FilmStore.Wish(
                        FilmSituation.newest(content, new FilmSituation.Item(FilmTake.Kind.LINE, line.id()))
                                .orElseThrow().id(),
                        FilmTake.Status.SUCCEEDED, new FilmTake.With(line.words(), voice, null)))
                .toList();
        assertThat(wishes).hasSize(2);
        assertThat(store.change(filmId, null, content.film().updatedAt(), wishes, Instant.now())).isTrue();
        JsonNode after = work(token, id, film -> offers(film, "SHOOT"));

        assertThat(count("SELECT count(*) FROM film_take t JOIN film f ON f.id = t.film_id WHERE f.owner_id = ? "
                + "AND t.item_kind = 'line' AND t.try_number = 2 AND t.status = 'succeeded'", owner.id()))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM film_take t JOIN film f ON f.id = t.film_id WHERE f.owner_id = ? "
                + "AND t.again", owner.id())).isZero();
        assertThat(ledger(owner)).isEqualTo(after.path("spentCredits").asLong());
    }

    @Test
    void aLookWhosePicturesFailIsChargedForWhatWasMadeOnly() throws Exception {
        UserView owner = fundedMember("film-look-half", 100_000);
        String token = loginAs(owner);
        JsonNode board = storyboard(token);
        String id = board.path("id").asString();
        JsonNode girl = StreamSupport.stream(board.path("characters").spliterator(), false)
                .filter(it -> "Bé Na".equals(it.path("name").asString()))
                .findFirst().orElseThrow();
        long sheet = girl.path("picture").path("retryCredits").asLong();
        long pictures = board.path("scenes").get(0).path("picture").path("retryCredits").asLong()
                + board.path("scenes").get(2).path("picture").path("retryCredits").asLong();
        assertThat(sheet).isPositive();
        // From here a picture drawn from reference pictures comes out upright, which no clip can open on.
        when(images.generate(anyString(), any())).thenAnswer(call -> {
            ImageRequest asked = call.getArgument(1);
            boolean unfit = !asked.referenceImages().isEmpty();
            return new ImageOutcome.Generated(
                    List.of(new GeneratedImage(unfit ? ImageFixtures.png(36, 64) : picture(), "image/png")));
        });
        Map<String, Object> look = Map.of("subjectId", girl.path("id").asString(), "change", "a red dress",
                "after", girl.path("picture").path("tries").asInt(), "credits", sheet + pictures);

        assertThat(post("/api/v1/films/" + id + "/looks", token, look, String.class).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
        // The same press again, as after a lost answer.
        assertThat(post("/api/v1/films/" + id + "/looks", token, look, String.class).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        JsonNode drawn = work(token, id, film -> redrawn(film, 2, 1, 2));

        JsonNode redrawnGirl = StreamSupport.stream(drawn.path("characters").spliterator(), false)
                .filter(it -> "Bé Na".equals(it.path("name").asString()))
                .findFirst().orElseThrow().path("picture");
        assertThat(redrawnGirl.path("tries").asInt()).isEqualTo(2);
        assertThat(redrawnGirl.path("note").asString()).isEqualTo("a red dress");
        assertThat(drawn.path("scenes").get(0).path("picture").path("failureCode").asString())
                .isEqualTo("picture_unfit");
        assertThat(drawn.path("scenes").get(0).path("picture").path("behind").asBoolean()).isTrue();
        assertThat(drawn.path("scenes").get(1).path("picture").path("behind").asBoolean()).isFalse();
        assertThat(ledger(owner)).isEqualTo(drawn.path("spentCredits").asLong())
                .isEqualTo(board.path("spentCredits").asLong() + sheet);
    }

    @Test
    void aPictureDrawnAgainInAPartlyShotFilmStartsNoClipAndTheClipShotAgainOpensOnIt() throws Exception {
        UserView owner = fundedMember("film-part-shot", 100_000);
        String token = loginAs(owner);
        JsonNode board = storyboard(token);
        String id = board.path("id").asString();
        UUID filmId = UUID.fromString(id);
        long shoot = board.path("shootCredits").asLong();
        failNextClip = true;
        assertThat(post("/api/v1/films/" + id + "/shoot", token, Map.of("credits", shoot), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode stopped = work(token, id, film -> offers(film, "RESUME"));
        JsonNode failed = StreamSupport.stream(stopped.path("scenes").spliterator(), false)
                .filter(it -> "FAILED".equals(it.path("clip").path("state").asString()))
                .findFirst().orElseThrow();
        when(images.generate(anyString(), any())).thenReturn(new ImageOutcome.Generated(
                List.of(new GeneratedImage(picture(128), "image/png"))));

        assertThat(redo(token, stopped, failed, "")).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode drawn = work(token, id, film -> offers(film, "RESUME")
                && StreamSupport.stream(film.path("scenes").spliterator(), false)
                        .anyMatch(it -> it.path("picture").path("tries").asInt() == 2));

        assertThat(runsLike(owner, "film:%:CLIP:%")).isEqualTo(SECONDS.size());
        assertThat(jdbc.queryForObject("SELECT shoot_agreed_credits FROM film WHERE id = ?", Long.class, filmId))
                .isEqualTo(shoot);
        assertThat(ledger(owner)).isEqualTo(drawn.path("spentCredits").asLong());

        JsonNode scene = StreamSupport.stream(drawn.path("scenes").spliterator(), false)
                .filter(it -> it.path("id").asString().equals(failed.path("id").asString()))
                .findFirst().orElseThrow();
        received.clear();
        assertThat(reshoot(token, drawn, scene, null)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode done = work(token, id, film -> "DONE".equals(film.path("status").asString()));

        JsonNode frame = job("generate_video").path("inputs").get(0);
        String made = jdbc.queryForObject("SELECT output_key FROM film_take WHERE film_id = ? "
                + "AND item_kind = 'picture' AND item_id = ? AND try_number = 2", String.class, filmId,
                UUID.fromString(scene.path("id").asString()));
        assertThat(bytes(frame.path("objectKey").asString())).isEqualTo(bytes(made));
        assertThat(ledger(owner)).isEqualTo(done.path("spentCredits").asLong());
    }

    /** The press for another clip of the scene as {@code film} shows it. */
    private HttpStatusCode reshoot(String token, JsonNode film, JsonNode scene, String direction) {
        JsonNode clip = scene.path("clip");
        Map<String, Object> again = new HashMap<>();
        again.put("sceneId", scene.path("id").asString());
        again.put("after", clip.path("tries").asInt());
        again.put("note", direction);
        return call(HttpMethod.POST, "/api/v1/films/" + film.path("id").asString() + "/scenes/reshoot", token,
                Map.of("scenes", List.of(again), "credits", clip.path("retryCredits").asLong()));
    }

    /** Answers each question about a clip with the next of these, the last one from then on. */
    private void seesInClips(LlmJsonResult... answers) {
        AtomicInteger asked = new AtomicInteger();
        when(llm.generateJson(any(LlmSlotRequest.class))).thenAnswer(call -> {
            LlmSlotRequest request = call.getArgument(0);
            assertThat(request.slot()).isEqualTo("film-scene-check");
            looked.add(request);
            // Several clips are looked at at the same moment.
            return answers[Math.min(asked.getAndIncrement(), answers.length - 1)];
        });
    }

    private static LlmJsonResult seen(boolean extraPeople) {
        return new LlmJsonResult.Answered("{\"seen\":[\"A girl on a porch\"],\"framesReadable\":true,"
                + "\"extraPeople\":" + extraPeople + ",\"panelsOrCut\":false,\"photorealPerson\":false,"
                + "\"drawnText\":false}", "a-model", 3000, 90);
    }

    private HttpStatusCode check(String token, String film) {
        return call(HttpMethod.POST, "/api/v1/films/" + film + "/checks", token, null);
    }

    /** What is told of the clip in use of every scene, in film order; "" for one never asked for. */
    private static List<String> clipChecks(JsonNode film) {
        List<String> states = new ArrayList<>();
        film.path("scenes").forEach(scene -> scene.path("takes").forEach(take -> {
            if (take.path("inUse").asBoolean()) {
                states.add(take.path("check").path("state").asString(""));
            }
        }));
        return states;
    }

    private long checkUsage(UserView owner, String column) {
        return count("SELECT COALESCE(SUM(" + column + "), 0) FROM film_check_usage WHERE owner_id = ?", owner.id());
    }

    /** The film and its tries as they are stored, without the time of the last sweep. */
    private String storedFilm(JsonNode film) {
        UUID id = UUID.fromString(film.path("id").asString());
        return jdbc.queryForObject("SELECT (to_jsonb(f) - 'swept_at')::text FROM film f WHERE id = ?", String.class, id)
                + jdbc.queryForObject("SELECT jsonb_agg(to_jsonb(t) ORDER BY t.id)::text FROM film_take t "
                        + "WHERE film_id = ?", String.class, id);
    }

    @Test
    void clipsAreLookedAtOnceForNothingAndASceneIsShotAgainWithTheDirectionShown() throws Exception {
        UserView owner = fundedMember("film-check", 100_000);
        String token = loginAs(owner);
        JsonNode done = shot(token, storyboard(token));
        String id = done.path("id").asString();
        // Every step is charged and the film at rest before anything is compared.
        workUntil(() -> ledger(owner) == done.path("spentCredits").asLong()
                && count("SELECT count(*) FROM film WHERE owner_id = ? AND moving", owner.id()) == 0);
        assertThat(done.path("checkable").asInt()).isEqualTo(SECONDS.size());
        String before = storedFilm(done);
        jdbc.update("UPDATE credit_wallet SET balance = 0 WHERE user_id = ?", owner.id());
        seesInClips(seen(true), seen(false));
        noFramesOnce = true;

        ResponseEntity<String> pressed = post("/api/v1/films/" + id + "/checks", token, null, String.class);
        assertThat(pressed.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        // No clip can be judged yet: the jobs for its frames are answered below.
        assertThat(clipChecks(JSON.readTree(pressed.getBody()))).hasSize(SECONDS.size()).containsOnly("CHECKING");
        assertThat(check(token, id)).as("a second press").isEqualTo(HttpStatus.ACCEPTED);
        JsonNode checked = work(token, id, film -> clipChecks(film).stream()
                .allMatch(state -> state.equals("CLEAR") || state.equals("PROBLEM")));

        assertThat(clipChecks(checked)).containsExactlyInAnyOrder("PROBLEM", "PROBLEM", "CLEAR", "CLEAR");
        assertThat(checked.path("checkable").asInt()).isZero();
        assertThat(looked).hasSize(3).allSatisfy(request -> assertThat(request.images()).hasSize(2));
        assertThat(runsLike(owner, "film:%:CHECK:%")).isEqualTo(4);
        assertThat(checkUsage(owner, "checks")).isEqualTo(4);
        assertThat(checkUsage(owner, "input_tokens")).isEqualTo(9000);
        assertThat(storedFilm(checked)).isEqualTo(before);
        assertThat(checked.path("offers")).isEqualTo(done.path("offers"));
        assertThat(checked.path("spentCredits")).isEqualTo(done.path("spentCredits"));
        assertThat(ledger(owner)).isEqualTo(done.path("spentCredits").asLong());
        assertThat(count("SELECT count(*) FROM credit_ledger l JOIN workflow_run r ON r.id = l.run_id "
                + "WHERE r.owner_id = ? AND r.request_key LIKE 'film:%:CHECK:%'", owner.id())).isZero();

        Map<String, JsonNode> problems = new HashMap<>();
        checked.path("scenes").forEach(scene -> scene.path("takes").get(0).path("check").path("findings")
                .forEach(finding -> problems.put(finding.asString(), scene)));
        assertThat(problems).containsOnlyKeys("EXTRA_PEOPLE", "NO_PICTURE");
        assertThat(problems.get("NO_PICTURE").path("takes").get(0).path("check").path("direction").isString())
                .isFalse();
        JsonNode crowded = problems.get("EXTRA_PEOPLE");
        String direction = crowded.path("takes").get(0).path("check").path("direction").asString();
        assertThat(direction).startsWith("Trong cảnh chỉ có B").endsWith("từ đầu đến cuối.");

        jdbc.update("UPDATE credit_wallet SET balance = 100000 WHERE user_id = ?", owner.id());
        long price = crowded.path("clip").path("retryCredits").asLong();
        received.clear();
        assertThat(reshoot(token, checked, crowded, direction)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode again = work(token, id, film -> offers(film, "REBUILD"));
        JsonNode takes = again.path("scenes").get(crowded.path("position").asInt() - 1).path("takes");
        assertThat(takes).extracting(take -> take.path("inUse").asBoolean()).containsExactly(false, true);
        assertThat(takes.get(1).path("note").asString()).isEqualTo(direction);
        assertThat(job("generate_video").path("params").path("payload").path("prompt").asString())
                .contains("<<<" + direction + ">>>");
        assertThat(takes.get(0).path("check").path("state").asString()).isEqualTo("PROBLEM");
        assertThat(again.path("checkable").asInt()).as("the new clip").isEqualTo(1);
        assertThat(again.path("spentCredits").asLong()).isEqualTo(done.path("spentCredits").asLong() + price);
        assertThat(looked).as("nothing is looked at by itself").hasSize(3);
    }

    @Test
    void aClipNoModelJudgedIsNeverClearAndIsAskedForThreeTimesAtMost() throws Exception {
        UserView owner = fundedMember("film-check-down", 100_000);
        String token = loginAs(owner);
        JsonNode board = storyboard(token);
        String id = board.path("id").asString();
        assertThat(check(token, id)).as("not finished").isEqualTo(HttpStatus.CONFLICT);
        shot(token, board);
        String stranger = loginAs(newUser("film-check-stranger"));
        assertThat(check(stranger, id)).isEqualTo(HttpStatus.NOT_FOUND);
        when(llm.canServe("film-scene-check")).thenReturn(false);
        assertThat(check(token, id)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        when(llm.canServe("film-scene-check")).thenReturn(true);
        seesInClips(new LlmJsonResult.Failed(LlmJsonResult.Kind.UPSTREAM));

        for (int press = 1; press <= 3; press++) {
            assertThat(check(token, id)).isEqualTo(HttpStatus.ACCEPTED);
            JsonNode tried = work(token, id, film -> clipChecks(film).stream().allMatch("UNKNOWN"::equals));
            assertThat(looked).hasSize(press * SECONDS.size());
            assertThat(tried.path("checkable").asInt()).isEqualTo(press < 3 ? SECONDS.size() : 0);
            if (press == 1) {
                jdbc.update("UPDATE film_check_usage SET checks = 98 WHERE owner_id = ?", owner.id());
                assertThat(check(token, id)).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                jdbc.update("UPDATE film_check_usage SET checks = 4 WHERE owner_id = ?", owner.id());
            }
        }
        assertThat(check(token, id)).as("nothing left to ask").isEqualTo(HttpStatus.ACCEPTED);

        assertThat(clipChecks(read(get("/api/v1/films/" + id, token, String.class)))).containsOnly("UNKNOWN");
        assertThat(checkUsage(owner, "checks")).isEqualTo(12);
        assertThat(checkUsage(owner, "input_tokens")).isZero();
        assertThat(runsLike(owner, "film:%:CHECK:%")).isEqualTo(12);
    }

    @Test
    void aFilmDeletedWhileItsClipsAreLookedAtKeepsNoResultAndWhatTheAnswerCostStaysCounted() throws Exception {
        UserView owner = fundedMember("film-check-deleted", 100_000);
        String token = loginAs(owner);
        String id = shot(token, storyboard(token)).path("id").asString();
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        when(llm.generateJson(any(LlmSlotRequest.class))).thenAnswer(call -> {
            asked.countDown();
            answer.await();
            return seen(true);
        });
        try {
            assertThat(check(token, id)).isEqualTo(HttpStatus.ACCEPTED);
            workUntil(() -> asked.getCount() == 0);
            assertThat(call(HttpMethod.DELETE, "/api/v1/films/" + id, token, null)).isEqualTo(HttpStatus.NO_CONTENT);
            assertThat(check(token, id)).isEqualTo(HttpStatus.NOT_FOUND);
        } finally {
            answer.countDown();
        }
        workUntil(() -> checkUsage(owner, "input_tokens") > 0);
        String rows = "SELECT count(*) FROM film_scene_check c JOIN film f ON f.id = c.film_id WHERE f.owner_id = ?";
        assertThat(count(rows, owner.id())).isZero();

        ItemRef trashed = new ItemRef("film", id);
        assertThat(trash.restore(owner.id(), trashed).status()).isEqualTo(TrashItemActions.Status.SUCCEEDED);
        JsonNode back = read(get("/api/v1/films/" + id, token, String.class));
        assertThat(clipChecks(back)).containsOnly("");
        assertThat(back.path("checkable").asInt()).isEqualTo(SECONDS.size());
        assertThat(count(rows, owner.id())).as("no check starts by itself").isZero();

        assertThat(call(HttpMethod.DELETE, "/api/v1/films/" + id, token, null)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(trash.purge(owner.id(), trashed).status()).isEqualTo(TrashItemActions.Status.SUCCEEDED);
        assertThat(checkUsage(owner, "input_tokens")).isPositive();
    }

    /** Asks once: the default Apache client sends a request again after a 503 or a 429. */
    private ResponseEntity<String> ask(String token, String film, String question) {
        TestRestTemplate once = new TestRestTemplate(new RestTemplateBuilder()
                .requestFactoryBuilder(ClientHttpRequestFactoryBuilder.jdk())
                .rootUri(restTemplate.getRootUri()));
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return once.exchange("/api/v1/films/" + film + "/assistant", HttpMethod.POST,
                new HttpEntity<>(Map.of("question", question), headers), String.class);
    }

    /** What the film assistant is answered with; what it was asked is among the {@code looked} ones. */
    private void answersTheAssistant(LlmJsonResult answer) {
        when(llm.generateJson(any(LlmSlotRequest.class))).thenAnswer(call -> {
            LlmSlotRequest request = call.getArgument(0);
            assertThat(request.slot()).isEqualTo("film-assistant");
            looked.add(request);
            return answer;
        });
    }

    private long askUsage(UserView owner, String column) {
        return count("SELECT COALESCE(SUM(" + column + "), 0) FROM film_assistant_usage WHERE owner_id = ?",
                owner.id());
    }

    @Test
    void aQuestionChangesNothingAndWhatIsProposedIsPressedWithTheWordsShown() throws Exception {
        UserView owner = fundedMember("film-assistant", 100_000);
        String token = loginAs(owner);
        JsonNode done = shot(token, storyboard(token));
        String id = done.path("id").asString();
        // Every step is charged and the film at rest before anything is compared.
        workUntil(() -> ledger(owner) == done.path("spentCredits").asLong()
                && count("SELECT count(*) FROM film WHERE owner_id = ? AND moving", owner.id()) == 0);
        String before = storedFilm(done);
        jdbc.update("UPDATE credit_wallet SET balance = 0 WHERE user_id = ?", owner.id());
        answersTheAssistant(new LlmJsonResult.Answered("{\"actions\":[{\"pick\":\"TRY 1\",\"words\":\" áo   xanh "
                + "[cười] \"},{\"pick\":\"PICTURE 1\",\"words\":\"áo xanh\"}],\"reply\":\"Bấm nút để thử.\"}",
                "a-model", 4500, 90));

        JsonNode answer = read(ask(token, id, "Cho áo màu xanh"));

        assertThat(answer.path("reply").asString()).isEqualTo("Bấm nút để thử.");
        assertThat(answer.path("dropped").asBoolean()).as("a finished film draws no picture again").isTrue();
        assertThat(answer.path("proposals").size()).isEqualTo(1);
        JsonNode proposal = answer.path("proposals").get(0);
        assertThat(proposal.path("kind").asString()).isEqualTo("TRY");
        assertThat(proposal.path("id").asString()).isEqualTo(firstScene(done).path("id").asString());
        assertThat(proposal.path("after").asInt()).isEqualTo(firstScene(done).path("picture").path("tries").asInt());
        String words = proposal.path("words").asString();
        assertThat(words).isEqualTo("áo xanh");
        assertThat(looked).hasSize(1);
        assertThat(looked.getFirst().userText()).contains("Cho áo màu xanh", "TRY 1").doesNotContain(id, "http",
                owner.id().toString(), owner.email());
        assertThat(askUsage(owner, "asks")).isEqualTo(1);
        assertThat(askUsage(owner, "input_tokens")).isEqualTo(4500);
        assertThat(storedFilm(done)).isEqualTo(before);
        assertThat(ledger(owner)).isEqualTo(done.path("spentCredits").asLong());

        jdbc.update("UPDATE credit_wallet SET balance = 100000 WHERE user_id = ?", owner.id());
        assertThat(preview(token, done, words)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode tried = work(token, id, FilmRoundTripIT::previewed);
        assertThat(firstScene(tried).path("preview").path("drawing").path("note").asString()).isEqualTo(words);
    }

    @Test
    void aQuestionIsRefusedForAStrangerWithoutWordsWithoutAModelAndAboveTheLimits() throws Exception {
        UserView owner = fundedMember("film-assistant-refused", 100_000);
        String token = loginAs(owner);
        String id = storyboard(token).path("id").asString();
        answersTheAssistant(new LlmJsonResult.Failed(LlmJsonResult.Kind.UPSTREAM));

        assertThat(ask(loginAs(newUser("film-assistant-stranger")), id, "Phim gì?").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        ResponseEntity<String> empty = ask(token, id, " ");
        assertThat(empty.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(JSON.readTree(empty.getBody()).path("code").asString()).isEqualTo("FILM_QUESTION");
        when(llm.canServe("film-assistant")).thenReturn(false);
        assertThat(ask(token, id, "Phim gì?").getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        when(llm.canServe("film-assistant")).thenReturn(true);
        assertThat(askUsage(owner, "asks")).isZero();
        assertThat(looked).isEmpty();

        ResponseEntity<String> down = ask(token, id, "Phim gì?");
        assertThat(down.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(JSON.readTree(down.getBody()).path("code").asString()).isEqualTo("FILM_ASSISTANT_UNAVAILABLE");
        assertThat(looked).as("not asked again").hasSize(1);
        assertThat(askUsage(owner, "asks")).isEqualTo(1);

        jdbc.update("UPDATE film_assistant_usage SET asks = 100 WHERE owner_id = ?", owner.id());
        ResponseEntity<String> tomorrow = ask(token, id, "Phim gì?");
        assertThat(tomorrow.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        JsonNode limit = JSON.readTree(tomorrow.getBody());
        assertThat(limit.path("code").asString()).isEqualTo("FILM_ASKS_PER_DAY");
        assertThat(limit.path("limit").asInt()).isEqualTo(100);
        assertThat(Instant.parse(limit.path("reopensAt").asString())).isAfter(Instant.now());
        assertThat(looked).hasSize(1);

        // One question more is let through every three seconds, so a slow run needs more than twenty.
        String code = "";
        for (int question = 0; question < 40 && !code.equals("FILM_ASKS_PER_MINUTE"); question++) {
            code = JSON.readTree(ask(token, id, "Phim gì?").getBody()).path("code").asString();
        }
        assertThat(code).isEqualTo("FILM_ASKS_PER_MINUTE");
        assertThat(askUsage(owner, "asks")).isEqualTo(100);
    }

    private HttpStatusCode choose(String token, JsonNode film, JsonNode scene, JsonNode take) {
        return call(HttpMethod.PUT, "/api/v1/films/" + film.path("id").asString() + "/scenes/"
                + scene.path("id").asString() + "/take", token, Map.of("takeId", take.path("id").asString()));
    }

    private static JsonNode firstScene(JsonNode film) {
        return film.path("scenes").get(0);
    }

    private static String clipFile(JsonNode film) {
        return firstScene(film).path("clip").path("url").asString().split("\\?")[0];
    }

    /** Whether the newest join was made from this take. */
    private boolean joined(JsonNode film, JsonNode take) {
        return jdbc.queryForObject("SELECT made_with::text FROM film_take WHERE film_id = ? AND item_kind = 'join' "
                + "ORDER BY try_number DESC LIMIT 1", String.class, UUID.fromString(film.path("id").asString()))
                .contains(take.path("id").asString());
    }

    @Test
    void aSceneOfAFinishedFilmIsShotOnceMoreBesideALineAndTheEarlierClipIsPutBackForNothing() throws Exception {
        UserView owner = fundedMember("film-retake", 100_000);
        String token = loginAs(owner);
        JsonNode done = shot(token, storyboard(token));
        String id = done.path("id").asString();
        long clip = firstScene(done).path("clip").path("retryCredits").asLong();
        long reading = firstLine(done).path("sound").path("retryCredits").asLong();
        assertThat(clip).isPositive();
        received.clear();
        held.clear();
        holdClips = true;

        assertThat(reshoot(token, done, firstScene(done), "Máy lùi chậm")).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(reshoot(token, done, firstScene(done), "Máy lùi chậm")).isEqualTo(HttpStatus.CONFLICT);
        workUntil(() -> held.size() == 1);
        JsonNode making = read(get("/api/v1/films/" + id, token, String.class));
        assertThat(making.path("status").asString()).isEqualTo("DONE");
        assertThat(clipFile(making)).isEqualTo(clipFile(done));
        assertThat(playedFile(making)).isEqualTo(playedFile(done));
        assertThat(call(HttpMethod.POST, "/api/v1/films/" + id + "/items/" + firstLine(done).path("id").asString()
                + "/redo", token, Map.of("kind", "LINE", "after", 1, "credits", reading)))
                .isEqualTo(HttpStatus.ACCEPTED);
        work(token, id, film -> firstLine(film).path("sound").path("tries").asInt() == 2
                && "DONE".equals(firstLine(film).path("sound").path("state").asString()));
        holdClips = false;
        answer(held.getFirst());
        JsonNode changed = work(token, id, film -> offers(film, "REBUILD"));

        JsonNode takes = firstScene(changed).path("takes");
        assertThat(takes).extracting(take -> take.path("inUse").asBoolean()).containsExactly(false, true);
        assertThat(takes.get(1).path("note").asString()).isEqualTo("Máy lùi chậm");
        assertThat(job("generate_video").path("params").path("payload").path("prompt").asString())
                .contains("<<<Máy lùi chậm>>>");
        assertThat(clipFile(changed)).isNotEqualTo(clipFile(done));
        assertThat(runsLike(owner, "film:%:CLIP:%")).isEqualTo(SECONDS.size() + 1);
        assertThat(changed.path("spentCredits").asLong())
                .isEqualTo(done.path("spentCredits").asLong() + clip + reading);
        assertThat(ledger(owner)).isEqualTo(changed.path("spentCredits").asLong());
        assertThat(reshoot(token, done, firstScene(done), null)).as("the first press once more")
                .isEqualTo(HttpStatus.CONFLICT);

        assertThat(rebuild(token, changed)).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(choose(token, changed, firstScene(changed), takes.get(0))).as("while it is put together")
                .isEqualTo(HttpStatus.CONFLICT);
        JsonNode rebuilt = work(token, id, FilmRoundTripIT::upToDate);
        assertThat(joined(rebuilt, takes.get(1))).isTrue();

        JsonNode other = rebuilt.path("scenes").get(1);
        assertThat(choose(token, rebuilt, firstScene(rebuilt), other.path("takes").get(0)))
                .as("a take of another scene").isEqualTo(HttpStatus.CONFLICT);
        assertThat(choose(token, rebuilt, firstScene(rebuilt), takes.get(0))).isEqualTo(HttpStatus.OK);
        JsonNode back = read(get("/api/v1/films/" + id, token, String.class));
        assertThat(clipFile(back)).isEqualTo(clipFile(done));
        assertThat(offers(back, "REBUILD")).isTrue();
        assertThat(back.path("rebuild").path("credits").asLong()).isEqualTo(150);
        assertThat(choose(token, rebuilt, firstScene(rebuilt), takes.get(1))).isEqualTo(HttpStatus.OK);
        assertThat(upToDate(read(get("/api/v1/films/" + id, token, String.class)))).isTrue();
        assertThat(ledger(owner)).isEqualTo(rebuilt.path("spentCredits").asLong());
        assertThat(runsLike(owner, "film:%:CLIP:%")).isEqualTo(SECONDS.size() + 1);
    }

    @Test
    void aClipThatFailsWhenShotAgainIsGivenBackAndTheEarlierOneStaysWithTheReason() throws Exception {
        UserView owner = fundedMember("film-retake-failed", 100_000);
        String token = loginAs(owner);
        JsonNode done = shot(token, storyboard(token));
        String id = done.path("id").asString();
        failNextClip = true;

        assertThat(reshoot(token, done, firstScene(done), null)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode failed = work(token, id,
                film -> firstScene(film).path("clip").path("failureCode").isString());

        assertThat(firstScene(failed).path("clip").path("state").asString()).isEqualTo("DONE");
        assertThat(clipFile(failed)).isEqualTo(clipFile(done));
        assertThat(upToDate(failed)).isTrue();
        assertThat(failed.path("spentCredits").asLong()).isEqualTo(done.path("spentCredits").asLong());
        assertThat(ledger(owner)).isEqualTo(done.path("spentCredits").asLong());

        assertThat(reshoot(token, failed, firstScene(failed), null)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode changed = work(token, id, film -> offers(film, "REBUILD"));
        assertThat(firstScene(changed).path("clip").path("tries").asInt()).isEqualTo(3);
        assertThat(ledger(owner)).isEqualTo(changed.path("spentCredits").asLong());
        assertThat(jdbc.queryForObject("SELECT count(DISTINCT made_with -> 'sources') FROM film_take "
                + "WHERE film_id = ? AND item_kind = 'clip' AND item_id = ?", Long.class, UUID.fromString(id),
                UUID.fromString(firstScene(done).path("id").asString()))).as("each opened on the same picture")
                .isEqualTo(1);
    }

    /** The press for a change tried on the first scene as {@code film} shows it. */
    private HttpStatusCode preview(String token, JsonNode film, String change) {
        JsonNode scene = firstScene(film);
        return call(HttpMethod.POST, "/api/v1/films/" + film.path("id").asString() + "/scenes/"
                + scene.path("id").asString() + "/change", token, Map.of("change", change, "after",
                scene.path("picture").path("tries").asInt(), "credits", scene.path("changeCredits").asLong(0)));
    }

    /** The press for a clip of the first scene shot from the preview {@code film} shows. */
    private HttpStatusCode shootPreview(String token, JsonNode film) {
        JsonNode scene = firstScene(film);
        return call(HttpMethod.POST, "/api/v1/films/" + film.path("id").asString() + "/scenes/reshoot", token,
                Map.of("scenes", List.of(Map.of("sceneId", scene.path("id").asString(),
                        "after", scene.path("clip").path("tries").asInt(),
                        "preview", scene.path("preview").path("id").asString())),
                        "credits", scene.path("clip").path("retryCredits").asLong()));
    }

    private static boolean previewed(JsonNode film) {
        return firstScene(film).path("preview").path("id").isString()
                && "DONE".equals(firstScene(film).path("preview").path("drawing").path("state").asString());
    }

    /** The bytes the newest clip job opens on. */
    private byte[] firstFrame() {
        JsonNode clip = received.stream().filter(job -> "generate_video".equals(job.path("capability").asString()))
                .reduce((older, newer) -> newer).orElseThrow();
        return bytes(clip.path("inputs").get(0).path("objectKey").asString());
    }

    /** From here each picture drawn is this wide, so that its bytes tell it from the others. */
    private void drawsWide(int width) {
        when(images.generate(anyString(), any())).thenReturn(new ImageOutcome.Generated(
                List.of(new GeneratedImage(picture(width), "image/png"))));
    }

    @Test
    void aChangeIsDrawnOnceWithoutAClipAndTheClipShotFromItOpensOnItAndKeepsIt() throws Exception {
        UserView owner = fundedMember("film-preview", 100_000);
        String token = loginAs(owner);
        JsonNode board = storyboard(token);
        assertThat(preview(token, board, "áo đỏ")).as("not finished").isEqualTo(HttpStatus.CONFLICT);
        JsonNode done = shot(token, board);
        String id = done.path("id").asString();
        long picture = firstScene(done).path("changeCredits").asLong();
        long clip = firstScene(done).path("clip").path("retryCredits").asLong();
        long drawnBefore = runsLike(owner, "film:%:PICTURE:%");
        assertThat(picture).isPositive();
        assertThat(preview(token, done, " ")).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        drawsWide(128);
        received.clear();

        List<CompletableFuture<HttpStatusCode>> presses = IntStream.range(0, 2)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> preview(token, done, "áo đỏ")))
                .toList();
        assertThat(presses).extracting(CompletableFuture::join)
                .containsExactlyInAnyOrder(HttpStatus.ACCEPTED, HttpStatus.CONFLICT);
        JsonNode tried = work(token, id, FilmRoundTripIT::previewed);

        assertThat(runsLike(owner, "film:%:PICTURE:%")).isEqualTo(drawnBefore + 1);
        assertThat(received).as("no clip and no step").isEmpty();
        assertThat(tried.path("spentCredits").asLong()).isEqualTo(done.path("spentCredits").asLong() + picture);
        assertThat(ledger(owner)).isEqualTo(tried.path("spentCredits").asLong());
        assertThat(upToDate(tried)).isTrue();
        assertThat(firstScene(tried).path("picture").path("url").asString().split("\\?")[0])
                .isEqualTo(firstScene(done).path("picture").path("url").asString().split("\\?")[0]);

        List<CompletableFuture<HttpStatusCode>> applied = IntStream.range(0, 2)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> shootPreview(token, tried)))
                .toList();
        assertThat(applied).extracting(CompletableFuture::join)
                .containsExactlyInAnyOrder(HttpStatus.ACCEPTED, HttpStatus.CONFLICT);
        JsonNode changed = work(token, id, film -> offers(film, "REBUILD"));
        assertThat(firstFrame()).isEqualTo(picture(128));
        assertThat(firstScene(changed).path("takes").size()).isEqualTo(2);
        assertThat(firstScene(changed).path("takes").get(1).path("change").asString()).isEqualTo("áo đỏ");
        assertThat(firstScene(changed).path("preview").isObject()).isFalse();
        assertThat(ledger(owner)).isEqualTo(changed.path("spentCredits").asLong())
                .isEqualTo(tried.path("spentCredits").asLong() + clip);
        assertThat(shootPreview(token, tried)).as("the first press once more").isEqualTo(HttpStatus.CONFLICT);

        assertThat(reshoot(token, changed, firstScene(changed), null)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode third = work(token, id, film -> firstScene(film).path("takes").size() == 3);
        assertThat(firstFrame()).as("a later clip keeps the change").isEqualTo(picture(128));

        assertThat(choose(token, third, firstScene(third), firstScene(third).path("takes").get(0)))
                .isEqualTo(HttpStatus.OK);
        JsonNode back = read(get("/api/v1/films/" + id, token, String.class));
        assertThat(reshoot(token, back, firstScene(back), null)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode fourth = work(token, id, film -> firstScene(film).path("takes").size() == 4);
        assertThat(firstFrame()).as("back at the first clip").isEqualTo(picture());
        assertThat(ledger(owner)).isEqualTo(fourth.path("spentCredits").asLong());
    }

    @Test
    void aPreviewThatCannotBeUsedIsGivenBackAndTheEarlierOneStaysWithTheReason() throws Exception {
        UserView owner = fundedMember("film-preview-failed", 100_000);
        String token = loginAs(owner);
        JsonNode done = shot(token, storyboard(token));
        String id = done.path("id").asString();
        assertThat(preview(token, done, "áo đỏ")).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode tried = work(token, id, FilmRoundTripIT::previewed);
        when(images.generate(anyString(), any())).thenReturn(new ImageOutcome.Generated(
                List.of(new GeneratedImage(ImageFixtures.png(36, 64), "image/png"))));

        assertThat(preview(token, tried, "trời mưa")).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode failed = work(token, id,
                film -> firstScene(film).path("preview").path("drawing").path("failureCode").isString());

        JsonNode kept = firstScene(failed).path("preview");
        assertThat(kept.path("id").asString()).isEqualTo(firstScene(tried).path("preview").path("id").asString());
        assertThat(kept.path("drawing").path("failureCode").asString()).isEqualTo("picture_unfit");
        assertThat(failed.path("status").asString()).isEqualTo("DONE");
        assertThat(failed.path("spentCredits").asLong()).isEqualTo(tried.path("spentCredits").asLong());
        assertThat(ledger(owner)).isEqualTo(failed.path("spentCredits").asLong());

        // Deleted and restored it is still there, and nothing starts.
        assertThat(call(HttpMethod.DELETE, "/api/v1/films/" + id, token, null)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(trash.restore(owner.id(), new ItemRef("film", id)).status())
                .isEqualTo(TrashItemActions.Status.SUCCEEDED);
        JsonNode back = read(get("/api/v1/films/" + id, token, String.class));
        assertThat(firstScene(back).path("preview").path("id").asString()).isEqualTo(kept.path("id").asString());
        assertThat(shootPreview(token, back)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode changed = work(token, id, film -> offers(film, "REBUILD"));
        assertThat(ledger(owner)).isEqualTo(changed.path("spentCredits").asLong());
    }

    private static JsonNode girl(JsonNode film) {
        return StreamSupport.stream(film.path("characters").spliterator(), false)
                .filter(it -> "Bé Na".equals(it.path("name").asString()))
                .findFirst().orElseThrow();
    }

    private HttpStatusCode lookOfTheGirl(String token, JsonNode film, String change) {
        return call(HttpMethod.POST, "/api/v1/films/" + film.path("id").asString() + "/looks", token,
                Map.of("subjectId", girl(film).path("id").asString(), "change", change, "after",
                        girl(film).path("picture").path("tries").asInt(), "credits",
                        girl(film).path("lookCredits").asLong()));
    }

    @Test
    void aLookAfterTheShootDrawsNothingAfterAFailedSheetAndElseOnePreviewForEachScene() throws Exception {
        UserView owner = fundedMember("film-look-shot", 100_000);
        String token = loginAs(owner);
        JsonNode done = shot(token, storyboard(token));
        String id = done.path("id").asString();
        long pictures = runsLike(owner, "film:%:PICTURE:%");
        long price = girl(done).path("lookCredits").asLong();
        assertThat(price).as("a sheet and two scenes")
                .isEqualTo(3 * firstScene(done).path("changeCredits").asLong());
        received.clear();
        when(images.generate(anyString(), any()))
                .thenReturn(new ImageOutcome.Failed(ImageOutcome.Reason.CONTENT_REFUSED, null, "no"));

        assertThat(lookOfTheGirl(token, done, "a red dress")).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode failed = work(token, id, film -> girl(film).path("picture").path("failureCode").isString());

        assertThat(runsLike(owner, "film:%:PICTURE:%")).isEqualTo(pictures);
        assertThat(failed.path("scenes")).noneMatch(scene -> scene.path("preview").isObject());
        assertThat(failed.path("spentCredits").asLong()).isEqualTo(done.path("spentCredits").asLong());
        assertThat(ledger(owner)).isEqualTo(done.path("spentCredits").asLong());

        drawsWide(128);
        assertThat(lookOfTheGirl(token, failed, "a red dress")).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode drawn = work(token, id, film -> previewed(film)
                && "DONE".equals(film.path("scenes").get(2).path("preview").path("drawing").path("state")
                        .asString("")));

        assertThat(runsLike(owner, "film:%:PICTURE:%")).isEqualTo(pictures + 2);
        assertThat(drawn.path("scenes").get(1).path("preview").isObject()).isFalse();
        assertThat(received).as("no clip").isEmpty();
        assertThat(upToDate(drawn)).isTrue();
        assertThat(drawn.path("spentCredits").asLong()).isEqualTo(done.path("spentCredits").asLong() + price);
        assertThat(ledger(owner)).isEqualTo(drawn.path("spentCredits").asLong());
    }

    @Test
    void aFilmThatStoppedAtItsMixIsResumedWithTheClipShotAgain() throws Exception {
        UserView owner = fundedMember("film-retake-resumed", 100_000);
        String token = loginAs(owner);
        JsonNode board = storyboard(token);
        String id = board.path("id").asString();
        failOnce = "compose_dub";
        assertThat(call(HttpMethod.POST, "/api/v1/films/" + id + "/shoot", token,
                Map.of("credits", board.path("shootCredits").asLong()))).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode stopped = work(token, id, film -> offers(film, "RESUME"));
        assertThat(stopped.path("status").asString()).isEqualTo("FAILED");

        assertThat(reshoot(token, stopped, firstScene(stopped), null)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode shot = work(token, id, film -> offers(film, "RESUME")
                && firstScene(film).path("takes").size() == 2);
        long rest = shot.path("shootCredits").asLong();
        assertThat(rest).as("join, mix and captions").isEqualTo(150);
        assertThat(runsLike(owner, "film:%:JOIN:%")).as("nothing goes on without a press").isEqualTo(1);

        assertThat(call(HttpMethod.POST, "/api/v1/films/" + id + "/resume", token, Map.of("credits", rest)))
                .isEqualTo(HttpStatus.ACCEPTED);
        JsonNode done = work(token, id, FilmRoundTripIT::upToDate);

        assertThat(joined(done, firstScene(done).path("takes").get(1))).isTrue();
        assertThat(runsLike(owner, "film:%:TRACK:%")).isEqualTo(1);
        assertThat(runsLike(owner, "film:%:JOIN:%")).isEqualTo(2);
        assertThat(done.path("spentCredits").asLong()).isEqualTo(shot.path("spentCredits").asLong() + rest);
        assertThat(ledger(owner)).isEqualTo(done.path("spentCredits").asLong());
    }

    private static JsonNode firstLine(JsonNode film) {
        return film.path("scenes").get(0).path("lines").get(0);
    }

    /** The first line of a finished film read once more, up to the offer of a rebuild. */
    private JsonNode readFirstLineAgain(String token, JsonNode film) throws Exception {
        String id = film.path("id").asString();
        JsonNode line = firstLine(film);
        int tries = line.path("sound").path("tries").asInt();
        assertThat(call(HttpMethod.POST, "/api/v1/films/" + id + "/items/" + line.path("id").asString() + "/redo",
                token, Map.of("kind", "LINE", "after", tries, "credits",
                        line.path("sound").path("retryCredits").asLong()))).isEqualTo(HttpStatus.ACCEPTED);
        return work(token, id, it -> offers(it, "REBUILD")
                && firstLine(it).path("sound").path("tries").asInt() == tries + 1);
    }

    private HttpStatusCode rebuild(String token, JsonNode film) {
        JsonNode offered = film.path("rebuild");
        return call(HttpMethod.POST, "/api/v1/films/" + film.path("id").asString() + "/rebuild", token,
                Map.of("after", offered.path("after").asInt(), "credits", offered.path("credits").asLong()));
    }

    /** Whether the finished film matches its lines and clips and nothing of it is being made. */
    private static boolean upToDate(JsonNode film) {
        return "DONE".equals(film.path("status").asString()) && !film.path("rebuild").isObject();
    }

    private static String playedFile(JsonNode film) {
        return film.path("film").path("playUrl").asString().split("\\?")[0];
    }

    @Test
    void newWordsOfAFinishedFilmAreReadOnceAndRebuiltOnceAndTheCaptionsShowThem() throws Exception {
        UserView owner = fundedMember("film-rebuild", 100_000);
        String token = loginAs(owner);
        JsonNode done = shot(token, storyboard(token));
        String id = done.path("id").asString();
        assertThat(upToDate(done)).isTrue();
        assertThat(offers(done, "REBUILD")).isFalse();
        JsonNode line = firstLine(done);
        long reading = line.path("sound").path("retryCredits").asLong();

        assertThat(call(HttpMethod.PUT, "/api/v1/films/" + id + "/lines/" + line.path("id").asString(), token,
                Map.of("words", "Bé Na đợi bà.", "after", 1, "credits", reading))).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode beingRead = read(get("/api/v1/films/" + id, token, String.class));
        assertThat(beingRead.path("status").asString()).isEqualTo("DONE");
        assertThat(playedFile(beingRead)).isEqualTo(playedFile(done));

        JsonNode changed = work(token, id, film -> offers(film, "REBUILD"));
        long price = changed.path("rebuild").path("credits").asLong();
        assertThat(price).isEqualTo(150);
        assertThat(playedFile(changed)).isEqualTo(playedFile(done));
        assertThat(call(HttpMethod.POST, "/api/v1/films/" + id + "/rebuild", token,
                Map.of("after", changed.path("rebuild").path("after").asInt() - 1, "credits", price)))
                .isEqualTo(HttpStatus.CONFLICT);

        received.clear();
        CountDownLatch together = new CountDownLatch(2);
        List<CompletableFuture<HttpStatusCode>> presses = IntStream.range(0, 2)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> {
                    together.countDown();
                    try {
                        together.await();
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                    return rebuild(token, changed);
                }))
                .toList();
        assertThat(presses).extracting(CompletableFuture::join)
                .containsExactly(HttpStatus.ACCEPTED, HttpStatus.ACCEPTED);
        JsonNode building = read(get("/api/v1/films/" + id, token, String.class));
        assertThat(building.path("status").asString()).isEqualTo("FINISHING");
        assertThat(playedFile(building)).isEqualTo(playedFile(done));
        assertThat(call(HttpMethod.PUT, "/api/v1/films/" + id + "/lines/" + line.path("id").asString(), token,
                Map.of("words", "Lời khác.", "after", 2, "credits", reading))).isEqualTo(HttpStatus.CONFLICT);
        JsonNode rebuilt = work(token, id, FilmRoundTripIT::upToDate);

        assertThat(playedFile(rebuilt)).isNotEqualTo(playedFile(done));
        assertThat(received).extracting(job -> job.path("capability").asString())
                .containsExactly("timeline_audio", "compose_dub", "caption_burn");
        assertThat(job("caption_burn").path("params").path("words").get(0).path("word").asString()).isEqualTo("Bé");
        assertThat(rebuilt.path("spentCredits").asLong())
                .isEqualTo(done.path("spentCredits").asLong() + reading + price);
        assertThat(ledger(owner)).isEqualTo(rebuilt.path("spentCredits").asLong());
        assertThat(runsLike(owner, "film:%:CLIP:%")).isEqualTo(SECONDS.size());

        // The first press once more, as after a lost answer.
        assertThat(rebuild(token, changed)).isEqualTo(HttpStatus.CONFLICT);
        assertThat(runsLike(owner, "film:%:CUT:%")).isEqualTo(2);
    }

    @Test
    void aRebuildWhoseMixFailsKeepsTheEarlierFilmAndTheNextPressPaysOnlyTheRest() throws Exception {
        UserView owner = fundedMember("film-rebuild-failed", 100_000);
        String token = loginAs(owner);
        JsonNode done = shot(token, storyboard(token));
        String id = done.path("id").asString();
        JsonNode changed = readFirstLineAgain(token, done);
        failOnce = "compose_dub";

        assertThat(rebuild(token, changed)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode failed = work(token, id, film -> film.path("rebuild").path("failureCode").isString());

        assertThat(failed.path("status").asString()).isEqualTo("DONE");
        assertThat(playedFile(failed)).isEqualTo(playedFile(done));
        assertThat(failed.path("rebuild").path("credits").asLong()).isEqualTo(100);
        assertThat(failed.path("spentCredits").asLong()).isEqualTo(changed.path("spentCredits").asLong() + 50);
        assertThat(ledger(owner)).isEqualTo(failed.path("spentCredits").asLong());
        assertThat(runsLike(owner, "film:%:CUT:%")).isEqualTo(1);
        assertThat(rebuild(token, changed)).as("the first press once more").isEqualTo(HttpStatus.CONFLICT);

        assertThat(rebuild(token, failed)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode rebuilt = work(token, id, FilmRoundTripIT::upToDate);

        assertThat(playedFile(rebuilt)).isNotEqualTo(playedFile(done));
        assertThat(runsLike(owner, "film:%:TRACK:%")).isEqualTo(2);
        assertThat(runsLike(owner, "film:%:JOIN:%")).isEqualTo(1);
        assertThat(runsLike(owner, "film:%:MIX:%")).isEqualTo(3);
        assertThat(runsLike(owner, "film:%:CUT:%")).isEqualTo(2);
        assertThat(rebuilt.path("spentCredits").asLong()).isEqualTo(changed.path("spentCredits").asLong() + 150);
        assertThat(ledger(owner)).isEqualTo(rebuilt.path("spentCredits").asLong());
    }

    /**
     * Waits for the run of a voice track and for its charge, which comes a moment later. The track stays under way: no
     * worker answers outside {@code work}.
     */
    private void voiceTrackUnderWay(UserView owner) throws InterruptedException {
        Instant deadline = Instant.now().plus(WAIT);
        while (count("SELECT count(*) FROM film_take t JOIN film f ON f.id = t.film_id WHERE f.owner_id = ? "
                + "AND t.item_kind = 'track' AND t.status = 'running' "
                + "AND EXISTS (SELECT 1 FROM credit_ledger l WHERE l.run_id = t.run_id)", owner.id()) != 1) {
            assertThat(Instant.now()).isBefore(deadline);
            Thread.sleep(50);
        }
    }

    @Test
    void aRebuildThatRunsOutOfCreditsMakesNoLaterStepAndTheNextPressPaysOnlyTheRest() throws Exception {
        UserView owner = fundedMember("film-rebuild-poor", 100_000);
        String token = loginAs(owner);
        JsonNode done = shot(token, storyboard(token));
        String id = done.path("id").asString();
        JsonNode changed = readFirstLineAgain(token, done);

        assertThat(rebuild(token, changed)).isEqualTo(HttpStatus.ACCEPTED);
        voiceTrackUnderWay(owner);
        jdbc.update("UPDATE credit_wallet SET balance = 0 WHERE user_id = ?", owner.id());
        JsonNode stopped = work(token, id, film -> film.path("rebuild").path("failureCode").isString());

        assertThat(stopped.path("rebuild").path("failureCode").asString()).isEqualTo("insufficient_credits");
        assertThat(stopped.path("rebuild").path("credits").asLong()).isEqualTo(100);
        assertThat(playedFile(stopped)).isEqualTo(playedFile(done));
        assertThat(stopped.path("spentCredits").asLong()).isEqualTo(changed.path("spentCredits").asLong() + 50);
        assertThat(ledger(owner)).isEqualTo(stopped.path("spentCredits").asLong());
        assertThat(runsLike(owner, "film:%:MIX:%")).isEqualTo(1);
        assertThat(runsLike(owner, "film:%:CUT:%")).isEqualTo(1);

        jdbc.update("UPDATE credit_wallet SET balance = 100000 WHERE user_id = ?", owner.id());
        assertThat(rebuild(token, stopped)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode rebuilt = work(token, id, FilmRoundTripIT::upToDate);

        assertThat(runsLike(owner, "film:%:TRACK:%")).isEqualTo(2);
        assertThat(rebuilt.path("spentCredits").asLong()).isEqualTo(changed.path("spentCredits").asLong() + 150);
        assertThat(ledger(owner)).isEqualTo(rebuilt.path("spentCredits").asLong());
    }

    @Test
    void aFilmDeletedWhileItIsPutTogetherPaysOnlyTheStepThatRanAndStartsNothingAfterARestore() throws Exception {
        UserView owner = fundedMember("film-rebuild-deleted", 100_000);
        String token = loginAs(owner);
        JsonNode done = shot(token, storyboard(token));
        String id = done.path("id").asString();
        JsonNode changed = readFirstLineAgain(token, done);

        assertThat(rebuild(token, changed)).isEqualTo(HttpStatus.ACCEPTED);
        voiceTrackUnderWay(owner);
        assertThat(call(HttpMethod.DELETE, "/api/v1/films/" + id, token, null)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(rebuild(token, changed)).isEqualTo(HttpStatus.NOT_FOUND);
        workUntil(() -> count("SELECT count(*) FROM film WHERE owner_id = ? AND moving", owner.id()) == 0);

        assertThat(trash.restore(owner.id(), new ItemRef("film", id)).status())
                .isEqualTo(TrashItemActions.Status.SUCCEEDED);
        ClusterJob sweep = jobs.stream().filter(job -> job.name().equals("film.drive")).findFirst().orElseThrow();
        for (int pass = 0; pass < 3; pass++) {
            sweep.run();
        }
        JsonNode back = read(get("/api/v1/films/" + id, token, String.class));
        assertThat(back.path("status").asString()).isEqualTo("DONE");
        assertThat(playedFile(back)).isEqualTo(playedFile(done));
        assertThat(offers(back, "REBUILD")).isTrue();
        assertThat(back.path("rebuild").path("credits").asLong()).isEqualTo(100);
        assertThat(back.path("spentCredits").asLong()).isEqualTo(changed.path("spentCredits").asLong() + 50);
        assertThat(ledger(owner)).isEqualTo(back.path("spentCredits").asLong());
        assertThat(runsLike(owner, "film:%:MIX:%")).isEqualTo(1);

        assertThat(rebuild(token, back)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode rebuilt = work(token, id, FilmRoundTripIT::upToDate);
        assertThat(ledger(owner)).isEqualTo(rebuilt.path("spentCredits").asLong());
    }

    @Test
    void aRebuiltFilmPlaysItsOwnersMusicAgainAndNoneAtTheSamePriceOnceTheFileIsGone() throws Exception {
        UserView owner = fundedMember("film-rebuild-music", 100_000);
        String token = loginAs(owner);
        JsonNode board = work(token, create(token, withMusic("own", upload(owner, "audio/wav", sound()))),
                film -> offers(film, "SHOOT"));
        UUID filmId = UUID.fromString(board.path("id").asString());

        JsonNode changed = readFirstLineAgain(token, shot(token, board));
        assertThat(changed.path("music").asString()).isEqualTo("own");
        received.clear();
        assertThat(rebuild(token, changed)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode rebuilt = work(token, filmId.toString(), FilmRoundTripIT::upToDate);
        assertThat(job("compose_dub").path("inputs")).extracting(input -> input.path("key").asString())
                .containsExactlyInAnyOrder("video", "voice", "background");

        delete(MEDIA_BUCKET, "content/film/" + store.find(filmId).orElseThrow().ownMusic());
        JsonNode again = readFirstLineAgain(token, rebuilt);
        assertThat(again.path("rebuild").path("credits").asLong())
                .isEqualTo(changed.path("rebuild").path("credits").asLong());
        received.clear();
        assertThat(rebuild(token, again)).isEqualTo(HttpStatus.ACCEPTED);
        JsonNode silent = work(token, filmId.toString(), FilmRoundTripIT::upToDate);

        assertThat(job("compose_dub").path("inputs")).extracting(input -> input.path("key").asString())
                .containsExactlyInAnyOrder("video", "voice");
        assertThat(silent.path("music").isString()).isFalse();
        assertThat(silent.path("spentCredits").asLong()).isEqualTo(again.path("spentCredits").asLong()
                + again.path("rebuild").path("credits").asLong());
        assertThat(ledger(owner)).isEqualTo(silent.path("spentCredits").asLong());
    }

    private static byte[] bytes(String objectKey) {
        try (S3Client objects = objectStore()) {
            return objects.getObjectAsBytes(request -> request.bucket(MEDIA_BUCKET).key(objectKey)).asByteArray();
        }
    }

    private long ledger(UserView owner) {
        return count("SELECT COALESCE(SUM(CASE WHEN kind = 'debit' THEN amount ELSE -amount END), 0) "
                + "FROM credit_ledger WHERE user_id = ? AND run_id IS NOT NULL", owner.id());
    }

    private String create(String token, Object body) {
        ResponseEntity<String> created = post("/api/v1/films", token, body, String.class);
        assertThat(created.getStatusCode()).as(created.getBody()).isEqualTo(HttpStatus.CREATED);
        return JSON.readTree(created.getBody()).path("id").asString();
    }

    private static JsonNode read(ResponseEntity<String> response) {
        assertThat(response.getStatusCode()).as(response.getBody()).isEqualTo(HttpStatus.OK);
        return JSON.readTree(response.getBody());
    }

    private static boolean offers(JsonNode film, String action) {
        for (JsonNode offer : film.path("offers")) {
            if (action.equals(offer.path("action").asString())) {
                return true;
            }
        }
        return false;
    }

    private JsonNode work(String token, String id, Predicate<JsonNode> reached) throws Exception {
        workUntil(() -> reached.test(read(get("/api/v1/films/" + id, token, String.class))));
        return read(get("/api/v1/films/" + id, token, String.class));
    }

    /** Answers every job that arrives, and sweeps as the job runner does, until the condition holds. */
    private void workUntil(java.util.function.BooleanSupplier reached) throws Exception {
        Instant deadline = Instant.now().plus(WAIT);
        List<ClusterJob> sweeps = jobs.stream().filter(job -> job.name().startsWith("film.")).toList();
        assertThat(sweeps).hasSize(2);
        Instant swept = Instant.now();
        while (!reached.getAsBoolean()) {
            assertThat(Instant.now()).isBefore(deadline);
            for (String queue : QUEUES) {
                Message message = rabbit.receive(queue, 100);
                if (message != null) {
                    answer(JSON.readTree(message.getBody()));
                }
            }
            // A failed run publishes no event, so only the sweep sees it.
            if (swept.plusSeconds(2).isBefore(Instant.now())) {
                sweeps.forEach(ClusterJob::run);
                swept = Instant.now();
            }
        }
    }

    /** Hears the words the line was read with, and what the voice adds. */
    private void hear(JsonNode job) {
        if (!answerHearings) {
            return;
        }
        UUID run = UUID.fromString(job.path("runId").asString());
        if (failHearingOf != null && failHearingOf.equals(
                jdbc.queryForObject("SELECT owner_id FROM workflow_run WHERE id = ?", UUID.class, run))) {
            failHearingOf = null;
            publish("media", job, "error",
                    "\"error\":{\"code\":\"input_rejected\",\"message\":\"no\",\"retryable\":false}");
            return;
        }
        String spoken = jdbc.queryForObject("SELECT t.made_with ->> 'words' FROM workflow_run r JOIN film_take t "
                + "ON r.request_key = 'film:' || t.film_id || ':HEARING:' || t.id || ':1' WHERE r.id = ?",
                String.class, run);
        List<Map<String, Object>> words = Stream.of((spoken + heardToo).split(" "))
                .map(word -> Map.<String, Object>of("word", word, "startMs", 0, "endMs", 100))
                .toList();
        publish("media", job, "completed", "\"outputs\":[],\"data\":" + JSON.writeValueAsString(Map.of("words", words)));
    }

    private void answer(JsonNode job) {
        String capability = job.path("capability").asString();
        if (capability.equals("hear_speech")) {
            hear(job);
            return;
        }
        received.add(job);
        String source = job.path("params").path("payload").path("sourceRevisionId").asString("");
        if (capability.equals(failOnce)) {
            failOnce = null;
            publish("media", job, "error",
                    "\"error\":{\"code\":\"contract_violation\",\"message\":\"no\",\"retryable\":false}");
            return;
        }
        switch (capability) {
            case "generate_speech" -> publish("provider", job, "completed", "\"outputs\":["
                    + stored(job, "speech.wav", "audio/wav") + "],\"data\":{\"profile\":\"vi_voice_v1\","
                    + "\"durationMs\":1500,\"provider\":\"fixture\",\"voice\":\"silence\",\"speed\":\"+0%\","
                    + "\"sourceRevisionId\":\"" + source + "\",\"idempotencyKey\":\"" + "a".repeat(64)
                    + "\",\"format\":\"wav\"}");
            case "generate_video" -> {
                if (holdClips) {
                    held.add(job);
                    return;
                }
                if (failNextClip) {
                    failNextClip = false;
                    publish("provider", job, "error",
                            "\"error\":{\"code\":\"run_timeout\",\"message\":\"too slow\",\"retryable\":false}");
                    return;
                }
                publish("provider", job, "completed", "\"outputs\":[" + stored(job, "clip.mp4", "video/mp4")
                        + "],\"data\":{\"profile\":\"vertical_ad_clip_v2\",\"durationSeconds\":"
                        + job.path("params").path("payload").path("durationSeconds").asInt()
                        + ",\"provider\":\"fixture\",\"model\":\"fixture\",\"aspectRatio\":\""
                        + job.path("params").path("payload").path("aspectRatio").asString() + "\","
                        + "\"resolution\":\"720p\",\"sourceRevisionId\":\"" + source + "\",\"idempotencyKey\":\""
                        + "a".repeat(64) + "\",\"providerTaskId\":\"task\",\"format\":\"mp4\"}");
            }
            case "timeline_audio" -> publish("media", job, "completed", "\"outputs\":["
                    + stored(job, "timeline.mp3", "audio/mpeg") + "],\"data\":{\"durationMs\":23000}");
            case "concat_video" -> publish("media", job, "completed", "\"outputs\":["
                    + stored(job, "video.mp4", "video/mp4") + "],\"data\":{\"durationMs\":23000}");
            case "compose_dub" -> publish("media", job, "completed", "\"outputs\":["
                    + stored(job, "video.mp4", "video/mp4") + "],\"data\":{\"targetMs\":23000}");
            case "caption_burn" -> {
                // A preview is a second picture unless the job asks for none.
                String preview = job.path("params").path("preview").asBoolean(true)
                        ? "," + stored(job, "preview.png", "image/png") : "";
                publish("media", job, "completed", "\"outputs\":[" + stored(job, "video.mp4", "video/mp4") + preview
                        + "],\"data\":{\"durationMs\":23000}");
            }
            case "clip_frames" -> {
                boolean none = noFramesOnce;
                noFramesOnce = false;
                publish("media", job, "completed", "\"outputs\":["
                        + (none ? "" : stored(job, "frames.jpg", "image/jpeg")) + "],\"data\":{\"frames\":"
                        + (none ? 0 : 4) + "}");
            }
            default -> throw new AssertionError("Unexpected job " + capability);
        }
    }

    private JsonNode job(String capability) {
        return received.stream().filter(job -> capability.equals(job.path("capability").asString()))
                .findFirst().orElseThrow();
    }

    private static String stored(JsonNode job, String name, String mime) {
        String key = job.path("outputPrefix").asString() + name;
        byte[] body = "fixture".getBytes(StandardCharsets.UTF_8);
        try (S3Client store = objectStore()) {
            store.putObject(request -> request.bucket(MEDIA_BUCKET).key(key).contentType(mime),
                    RequestBody.fromBytes(body));
        }
        return "{\"name\":\"" + name + "\",\"bucket\":\"" + MEDIA_BUCKET + "\",\"objectKey\":\"" + key
                + "\",\"mime\":\"" + mime + "\",\"bytes\":" + body.length + "}";
    }

    private void publish(String exchange, JsonNode job, String status, String rest) {
        String runId = job.path("runId").asString();
        MessageProperties message = new MessageProperties();
        message.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        message.setCorrelationId(runId);
        String body = "{\"schemaVersion\":\"1\",\"jobId\":\"" + job.path("jobId").asString() + "\",\"runId\":\""
                + runId + "\",\"attempt\":" + job.path("attempt").asInt() + ",\"deliveryCount\":0,\"status\":\""
                + status + "\"," + rest + ",\"finishedAt\":\"" + Instant.now() + "\",\"workerId\":\"test-worker\"}";
        rabbit.send(exchange, "result", new Message(body.getBytes(StandardCharsets.UTF_8), message));
    }

    private UserView fundedMember(String prefix, long balance) throws InterruptedException {
        UserView member = newUser(prefix);
        Instant deadline = Instant.now().plus(WAIT);
        while (count("SELECT count(*) FROM credit_wallet WHERE user_id = ?", member.id()) != 1) {
            assertThat(Instant.now()).isBefore(deadline);
            Thread.sleep(50);
        }
        jdbc.update("UPDATE credit_wallet SET balance = ? WHERE user_id = ?", balance, member.id());
        return member;
    }

    private long count(String sql, UUID ownerId) {
        return jdbc.queryForObject(sql, Long.class, ownerId);
    }

    private long runsLike(UserView owner, String key) {
        return jdbc.queryForObject("SELECT count(*) FROM workflow_run WHERE owner_id = ? AND request_key LIKE ?",
                Long.class, owner.id(), key);
    }
}
