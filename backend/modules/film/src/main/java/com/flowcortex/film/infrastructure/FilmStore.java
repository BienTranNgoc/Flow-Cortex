package com.flowcortex.film.infrastructure;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmNames;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Layout;
import com.flowcortex.film.domain.LineHearing;
import com.flowcortex.film.domain.SceneCheck;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The film tables. Every change of state is a conditional write and says whether it was this caller's, so two servers
 * never both take the same step.
 * <p>
 * Lock order: the advisory lock of a limit first, then the film row, then take rows. Nothing that holds a film row
 * asks for an advisory lock.
 */
@Repository
public class FilmStore {

    /**
     * A press for the next try after the take {@code takeId}, made with {@code asked} when that is changed. It counts
     * only while the take still has the status the press {@code saw}: one that failed and is then found to have
     * succeeded is not made, and paid, again.
     */
    public record Wish(UUID takeId, FilmTake.Status saw, FilmTake.With asked) {
    }

    /**
     * How long a running try holds a place in a limit of all films. The engine closes a silent or unclaimed run long
     * before this, so an older one belongs to a film no server can read any more and must not hold the place for ever.
     */
    private static final Duration RUNNING_COUNTED_FOR = Duration.ofHours(1);
    /** A try whose start gets no run gives its place to others after this. */
    private static final Duration STARTING_COUNTED_FOR = Duration.ofMinutes(2);
    /** The steps that put a film together, as SQL. */
    private static final String FINISHING_KINDS = "'track', 'join', 'mix', 'cut'";
    /** Whether the try {@code src} is one of the picture of a card, as SQL. */
    private static final String CARD_PICTURE = "src.item_kind = 'picture' AND EXISTS (SELECT 1 FROM film_scene s "
            + "WHERE s.id = src.item_id AND s.card_text IS NOT NULL)";
    /** A waiting film that has not asked for this long no longer comes before others. */
    private static final Duration TURN_KEPT_FOR = Duration.ofSeconds(60);

    /** The limits of all films; {@code name} fits {@code film.turn_lane}. */
    private enum Lane {
        CLIPS("clips", List.of("clip")),
        PICTURES("pictures", List.of("character", "place", "picture")),
        FINISHING("finish", List.of("join", "mix", "cut"));

        private final String name;
        private final List<String> kinds;

        Lane(String name, List<String> kinds) {
            this.name = name;
            this.kinds = kinds;
        }

        static Lane of(FilmTake.Kind kind) {
            return switch (kind) {
                case CLIP -> CLIPS;
                case CHARACTER, PLACE, PICTURE -> PICTURES;
                case JOIN, MIX, CUT -> FINISHING;
                case LINE, TRACK -> throw new IllegalArgumentException("No limit of all films for " + kind);
            };
        }
    }

    /** Stored settings are read strictly: one that cannot be read is an error, never ignored. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private static final RowMapper<Film> FILMS = (rs, i) -> new Film(
            rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class), rs.getString("title"),
            JSON.readValue(rs.getString("input"), Film.Input.class), rs.getString("style"), rs.getString("frame"),
            JSON.readValue(rs.getString("models"), Film.Models.class), rs.getInt("recipe_version"),
            rs.getObject("ceiling_credits", Long.class),
            Film.ScriptState.valueOf(rs.getString("script_state").toUpperCase(Locale.ROOT)),
            rs.getString("narrator_voice"), strings(rs.getString("left_out")), rs.getString("failure_code"),
            instant(rs, "failed_at"), rs.getObject("shoot_agreed_credits", Long.class),
            instant(rs, "shoot_started_at"), instant(rs, "created_at"), instant(rs, "updated_at"),
            instant(rs, "turn_since"), rs.getString("music_track"), instant(rs, "deleted_at"),
            rs.getObject("own_music", UUID.class), rs.getBoolean("own_music_gone"));

    private static final RowMapper<Film.Cast> CHARACTERS = (rs, i) -> new Film.Cast(
            rs.getObject("id", UUID.class), rs.getInt("position"), rs.getString("script_key"), rs.getString("name"),
            rs.getString("look"), rs.getString("voice"), rs.getObject("reference_id", UUID.class));

    private static final RowMapper<Film.Place> PLACES = (rs, i) -> new Film.Place(rs.getObject("id", UUID.class),
            rs.getInt("position"), rs.getString("script_key"), rs.getString("name"), rs.getString("look"),
            rs.getObject("reference_id", UUID.class));

    private static final RowMapper<Film.Scene> SCENES = (rs, i) -> new Film.Scene(rs.getObject("id", UUID.class),
            rs.getInt("position"), rs.getObject("place_id", UUID.class), rs.getInt("seconds"),
            rs.getString("time_of_day"), rs.getString("summary"), rs.getString("picture_description"),
            rs.getString("motion_description"),
            Arrays.asList(JSON.readValue(rs.getString("character_ids"), UUID[].class)), rs.getString("card_text"));

    private static final RowMapper<Film.Line> LINES = (rs, i) -> new Film.Line(rs.getObject("id", UUID.class),
            rs.getObject("scene_id", UUID.class), rs.getInt("position"), rs.getObject("speaker_id", UUID.class),
            rs.getString("words"), rs.getString("manner"));

    private static final RowMapper<FilmTake> TAKES = (rs, i) -> new FilmTake(
            rs.getObject("id", UUID.class),
            FilmTake.Kind.valueOf(rs.getString("item_kind").toUpperCase(Locale.ROOT)),
            rs.getObject("item_id", UUID.class), rs.getInt("try_number"),
            FilmTake.Status.valueOf(rs.getString("status").toUpperCase(Locale.ROOT)),
            rs.getObject("run_id", UUID.class), rs.getString("failure_code"), rs.getString("failure_message"),
            rs.getString("output_key") == null ? null : new FilmTake.Output(rs.getString("output_bucket"),
                    rs.getString("output_key"), rs.getString("output_mime")),
            rs.getObject("duration_ms", Integer.class), rs.getObject("credits", Long.class),
            instant(rs, "created_at"), instant(rs, "finished_at"), rs.getBoolean("again"),
            with(rs.getString("made_with")), with(rs.getString("asked")), rs.getObject("chosen_over", Integer.class));

    private static final RowMapper<LineHearing> HEARINGS = (rs, i) -> new LineHearing(
            rs.getObject("take_id", UUID.class), rs.getObject("run_id", UUID.class), instant(rs, "started_at"),
            instant(rs, "ended_at"), rs.getString("failure_code"), heard(rs.getString("heard")));

    private static final RowMapper<SceneCheck> CHECKS = (rs, i) -> check(rs);

    private final NamedParameterJdbcTemplate jdbc;

    public FilmStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Stores the film with its pictures and its confirmation. False, with nothing stored, when the owner's request key
     * already made a film, also in a race.
     */
    @Transactional
    public boolean insert(Film.New film) {
        if (!insertFilm(film)) {
            return false;
        }
        film.references().forEach(reference -> jdbc.update("""
                INSERT INTO film_reference (id, film_id, number, name, description)
                VALUES (:id, :film, :number, :name, :description)""",
                params("film", film.id()).addValue("id", reference.id()).addValue("number", reference.number())
                        .addValue("name", reference.name()).addValue("description", reference.description())));
        Film.Confirmation confirmation = film.confirmation();
        if (confirmation != null) {
            jdbc.update("""
                    INSERT INTO film_people_confirmation (film_id, owner_id, confirmed_at, language, text, picture_ids)
                    VALUES (:film, :owner, :now, :language, :text, CAST(:pictures AS jsonb))""",
                    params("film", film.id()).addValue("owner", film.ownerId())
                            .addValue("now", Timestamp.from(film.createdAt()))
                            .addValue("language", confirmation.language()).addValue("text", confirmation.text())
                            .addValue("pictures", JSON.writeValueAsString(confirmation.pictureIds())));
        }
        return true;
    }

    /** The pictures the film is drawn from, by their numbers. */
    public List<Film.Reference> references(UUID filmId) {
        return jdbc.query("SELECT id, number, name, description FROM film_reference WHERE film_id = :film "
                + "ORDER BY number", params("film", filmId),
                (rs, i) -> new Film.Reference(rs.getObject("id", UUID.class), rs.getInt("number"),
                        rs.getString("name"), rs.getString("description")));
    }

    /** A stored confirmation for pictures of real people; it stays when its film is deleted for good. */
    public record Confirmed(UUID filmId, UUID ownerId, Instant confirmedAt, Film.Confirmation confirmation) {
    }

    public Optional<Confirmed> confirmation(UUID filmId) {
        return jdbc.query("SELECT * FROM film_people_confirmation WHERE film_id = :film", params("film", filmId),
                (rs, i) -> new Confirmed(rs.getObject("film_id", UUID.class), rs.getObject("owner_id", UUID.class),
                        instant(rs, "confirmed_at"), new Film.Confirmation(rs.getString("language"),
                                rs.getString("text"),
                                Arrays.asList(JSON.readValue(rs.getString("picture_ids"), UUID[].class)))))
                .stream().findFirst();
    }

    private boolean insertFilm(Film.New film) {
        return jdbc.update("""
                INSERT INTO film (id, owner_id, request_key, given_input, input, style, frame, models, recipe_version,
                                  ceiling_credits, own_music, script_state, created_at, updated_at)
                VALUES (:film, :owner, :key, CAST(:given AS jsonb), CAST(:input AS jsonb), :style, :frame,
                        CAST(:models AS jsonb), :recipe, :ceiling, :music, 'writing', :now, :now)
                ON CONFLICT (owner_id, request_key) DO NOTHING""",
                params("film", film.id()).addValue("owner", film.ownerId()).addValue("key", film.requestKey())
                        .addValue("given", film.givenInput()).addValue("input", JSON.writeValueAsString(film.input()))
                        .addValue("style", film.style()).addValue("frame", film.frame())
                        .addValue("models", JSON.writeValueAsString(film.models()))
                        .addValue("recipe", film.recipeVersion()).addValue("ceiling", film.ceilingCredits())
                        .addValue("music", film.ownMusic())
                        .addValue("now", Timestamp.from(film.createdAt()))) == 1;
    }

    public Optional<UUID> findIdByRequestKey(UUID ownerId, String requestKey) {
        return jdbc.queryForList("SELECT id FROM film WHERE owner_id = :owner AND request_key = :key",
                params("owner", ownerId).addValue("key", requestKey), UUID.class).stream().findFirst();
    }

    /** A film of any owner; a caller acting for a member compares the owner. */
    public Optional<Film> find(UUID filmId) {
        return jdbc.query("SELECT * FROM film WHERE id = :film", params("film", filmId), FILMS).stream().findFirst();
    }

    /**
     * The film with all it holds, read from one state of the database: a press made meanwhile shows in all of it or
     * in none of it.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Film.Content> read(UUID filmId) {
        return find(filmId).map(this::content);
    }

    public Film.Content content(Film film) {
        MapSqlParameterSource of = params("film", film.id());
        return new Film.Content(film,
                jdbc.query("SELECT * FROM film_character WHERE film_id = :film ORDER BY position", of, CHARACTERS),
                jdbc.query("SELECT * FROM film_place WHERE film_id = :film ORDER BY position", of, PLACES),
                jdbc.query("SELECT * FROM film_scene WHERE film_id = :film ORDER BY position", of, SCENES),
                jdbc.query("SELECT * FROM film_line WHERE film_id = :film ORDER BY position", of, LINES),
                jdbc.query("SELECT * FROM film_take WHERE film_id = :film ORDER BY created_at, try_number", of,
                        TAKES),
                jdbc.query("SELECT * FROM film_line_hearing WHERE film_id = :film", of, HEARINGS),
                jdbc.query("SELECT * FROM film_scene_check WHERE film_id = :film", of, CHECKS));
    }

    /** The owner's films outside the Trash, newest first, with all they hold, in one query for each table. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Film.Content> readNewest(UUID ownerId, int limit) {
        return contents(jdbc.query("""
                SELECT * FROM film WHERE owner_id = :owner AND deleted_at IS NULL
                ORDER BY created_at DESC, id LIMIT :limit""",
                params("owner", ownerId).addValue("limit", limit), FILMS));
    }

    /** A sample with the name its mark gave it. */
    public record Sample(String name, Film.Content content) {
    }

    /** The films marked as samples and outside the Trash, the longest marked first, finished or not. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Sample> readSamples(int limit) {
        return samples("ORDER BY sample_at, id LIMIT :limit", params("limit", limit));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Sample> readSample(UUID filmId) {
        return samples("AND id = :film", params("film", filmId)).stream().findFirst();
    }

    private List<Sample> samples(String rest, MapSqlParameterSource of) {
        Map<UUID, String> names = new LinkedHashMap<>();
        List<Film> films = jdbc.query(
                "SELECT * FROM film WHERE sample_at IS NOT NULL AND deleted_at IS NULL " + rest, of, (rs, i) -> {
                    names.put(rs.getObject("id", UUID.class), rs.getString("sample_name"));
                    return FILMS.mapRow(rs, i);
                });
        return contents(films).stream()
                .map(content -> new Sample(names.get(content.film().id()), content))
                .toList();
    }

    private List<Film.Content> contents(List<Film> films) {
        if (films.isEmpty()) {
            return List.of();
        }
        MapSqlParameterSource of = params("films", films.stream().map(Film::id).toList());
        var characters = byFilm("SELECT * FROM film_character WHERE film_id IN (:films) ORDER BY position", of,
                CHARACTERS);
        var places = byFilm("SELECT * FROM film_place WHERE film_id IN (:films) ORDER BY position", of, PLACES);
        var scenes = byFilm("SELECT * FROM film_scene WHERE film_id IN (:films) ORDER BY position", of, SCENES);
        var lines = byFilm("SELECT * FROM film_line WHERE film_id IN (:films) ORDER BY position", of, LINES);
        var takes = byFilm("SELECT * FROM film_take WHERE film_id IN (:films) ORDER BY created_at, try_number", of,
                TAKES);
        return films.stream()
                .map(film -> new Film.Content(film, characters.getOrDefault(film.id(), List.of()),
                        places.getOrDefault(film.id(), List.of()), scenes.getOrDefault(film.id(), List.of()),
                        lines.getOrDefault(film.id(), List.of()), takes.getOrDefault(film.id(), List.of())))
                .toList();
    }

    private <T> Map<UUID, List<T>> byFilm(String sql, MapSqlParameterSource of, RowMapper<T> rows) {
        Map<UUID, List<T>> found = new HashMap<>();
        jdbc.query(sql, of, (RowCallbackHandler) rs -> found
                .computeIfAbsent(rs.getObject("film_id", UUID.class), film -> new ArrayList<>())
                .add(rows.mapRow(rs, 0)));
        return found;
    }

    /**
     * Moves the owner's film to the Trash and gives the title it had, "" for none; empty when there is no such film
     * outside the Trash. The agreed price goes with it, so that neither this film nor one restored from it starts
     * anything until its owner agrees to a price again; wishes not started and checks of clips without a result are
     * dropped and a script being written is ended. The film row before the take rows, as in startTake.
     */
    @Transactional
    public Optional<String> trash(UUID ownerId, UUID filmId, Instant now) {
        MapSqlParameterSource of = params("film", filmId).addValue("owner", ownerId)
                .addValue("now", Timestamp.from(now));
        Optional<String> title = jdbc.queryForList("""
                UPDATE film SET deleted_at = :now, updated_at = :now, ceiling_credits = NULL,
                    shoot_agreed_credits = CASE WHEN shoot_agreed_credits IS NULL THEN NULL ELSE 0 END,
                    turn_since = NULL, turn_lane = NULL,
                    failure_code = CASE WHEN script_state = 'writing' THEN 'film_deleted' ELSE failure_code END,
                    failed_at = CASE WHEN script_state = 'writing' THEN CAST(:now AS timestamptz) ELSE failed_at END,
                    moving = moving AND script_state <> 'writing',
                    script_state = CASE WHEN script_state = 'writing' THEN 'failed' ELSE script_state END
                WHERE id = :film AND owner_id = :owner AND deleted_at IS NULL
                RETURNING COALESCE(title, '')""", of, String.class).stream().findFirst();
        if (title.isPresent()) {
            jdbc.update("UPDATE film_take SET again = FALSE, asked = NULL WHERE film_id = :film AND again", of);
            jdbc.update("DELETE FROM film_scene_check WHERE film_id = :film AND ended_at IS NULL", of);
        }
        return title;
    }

    /** Clears the deletion and nothing else; false when the owner has no such film in the Trash. */
    public boolean restore(UUID ownerId, UUID filmId, Instant now) {
        return jdbc.update("""
                UPDATE film SET deleted_at = NULL, updated_at = :now
                WHERE id = :film AND owner_id = :owner AND deleted_at IS NOT NULL""",
                params("film", filmId).addValue("owner", ownerId).addValue("now", Timestamp.from(now))) == 1;
    }

    public enum Purge {
        PURGED, GONE, UNSETTLED
    }

    /** Deletes the owner's trashed film for good, its items and tries with it, once every try of it is settled. */
    @Transactional
    public Purge purge(UUID ownerId, UUID filmId) {
        MapSqlParameterSource of = params("film", filmId).addValue("owner", ownerId);
        if (jdbc.queryForList("""
                SELECT id FROM film WHERE id = :film AND owner_id = :owner AND deleted_at IS NOT NULL
                FOR UPDATE""", of, UUID.class).isEmpty()) {
            return Purge.GONE;
        }
        if (jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM film_take WHERE film_id = :film
                    AND (status IN ('starting', 'running') OR run_id IS NOT NULL AND finished_at IS NULL))""",
                of, Boolean.class)) {
            return Purge.UNSETTLED;
        }
        jdbc.update("DELETE FROM film WHERE id = :film", of);
        return Purge.PURGED;
    }

    /**
     * Gives the owner's film a name that a later script does not write over; false when there is no such film.
     * {@code updated_at} stays: no press is judged by the name.
     */
    public boolean rename(UUID ownerId, UUID filmId, String title) {
        return jdbc.update("""
                UPDATE film SET title = :title, title_given = TRUE
                WHERE id = :film AND owner_id = :owner AND deleted_at IS NULL""",
                params("film", filmId).addValue("owner", ownerId).addValue("title", title)) == 1;
    }

    /** Locks a film that is not in the Trash until the caller's transaction ends; false when there is none. */
    public boolean lockLive(UUID filmId) {
        return !jdbc.queryForList("SELECT id FROM film WHERE id = :film AND deleted_at IS NULL FOR UPDATE",
                params("film", filmId), UUID.class).isEmpty();
    }

    /** Marks a film as a sample under this name; one marked before keeps its place in the order. */
    public void markSample(UUID filmId, UUID adminId, String name, Instant now) {
        jdbc.update("""
                UPDATE film SET sample_at = COALESCE(sample_at, :now), sample_by = :admin, sample_name = :name
                WHERE id = :film""",
                params("film", filmId).addValue("admin", adminId).addValue("name", name)
                        .addValue("now", Timestamp.from(now)));
    }

    /** Also in the Trash, so that a restored film is no sample again; false when there is no such film. */
    public boolean unmarkSample(UUID filmId) {
        return jdbc.update("""
                UPDATE film SET sample_at = NULL, sample_by = NULL, sample_name = NULL
                WHERE id = :film""", params("film", filmId)) == 1;
    }

    /**
     * Takes the writing of a script, from nobody or from a holder whose claim is older than {@code staleBefore}, and
     * counts the attempt. Gives the attempt's number, or empty when the writing was not taken.
     */
    public OptionalInt claimWriting(UUID filmId, UUID claim, Instant now, Instant staleBefore) {
        return jdbc.queryForList("""
                UPDATE film SET writing_claim = :claim, writing_claimed_at = :now, updated_at = :now,
                                script_attempts = script_attempts + 1
                WHERE id = :film AND script_state = 'writing' AND deleted_at IS NULL
                  AND (writing_claimed_at IS NULL OR writing_claimed_at < :stale)
                RETURNING script_attempts""",
                params("film", filmId).addValue("claim", claim).addValue("now", Timestamp.from(now))
                        .addValue("stale", Timestamp.from(staleBefore)), Integer.class)
                .stream().mapToInt(Integer::intValue).findFirst();
    }

    /** Gives the claim back, only its holder's; {@code uncounted} takes the attempt off the count too. */
    public void releaseWriting(UUID filmId, UUID claim, boolean uncounted, Instant now) {
        jdbc.update("""
                UPDATE film SET writing_claim = NULL, writing_claimed_at = NULL, updated_at = :now,
                                script_attempts = script_attempts - :off
                WHERE id = :film AND script_state = 'writing' AND writing_claim = :claim""",
                params("film", filmId).addValue("claim", claim).addValue("off", uncounted ? 1 : 0)
                        .addValue("now", Timestamp.from(now)));
    }

    /**
     * Stores the script and every item of it at once, only for the holder of the claim. {@code musicTrack} is the
     * film's track for good, {@code null} for none.
     */
    @Transactional
    public boolean saveStoryboard(UUID filmId, UUID claim, Layout layout, String musicTrack, Instant now) {
        String title = freeTitle(filmId, layout.title());
        int rows = jdbc.update("""
                UPDATE film SET script_state = 'written',
                                title = CASE WHEN title_given THEN title ELSE :title END, narrator_voice = :narrator,
                                left_out = CAST(:leftOut AS jsonb), script = CAST(:script AS jsonb),
                                music_track = :music, updated_at = :now
                WHERE id = :film AND script_state = 'writing' AND writing_claim = :claim AND deleted_at IS NULL""",
                params("film", filmId).addValue("claim", claim).addValue("title", title)
                        .addValue("narrator", layout.narratorVoice())
                        .addValue("leftOut", JSON.writeValueAsString(layout.leftOut()))
                        .addValue("script", layout.scriptJson()).addValue("music", musicTrack)
                        .addValue("now", Timestamp.from(now)));
        if (rows == 0) {
            return false;
        }
        layout.characters().forEach(character -> jdbc.update("""
                INSERT INTO film_character (id, film_id, position, script_key, name, look, voice, reference_id)
                VALUES (:id, :film, :position, :key, :name, :look, :voice, :reference)""",
                params("film", filmId).addValue("id", character.id()).addValue("position", character.position())
                        .addValue("key", character.key()).addValue("name", character.name())
                        .addValue("look", character.look()).addValue("voice", character.voice())
                        .addValue("reference", character.referenceId())));
        layout.places().forEach(place -> jdbc.update("""
                INSERT INTO film_place (id, film_id, position, script_key, name, look, reference_id)
                VALUES (:id, :film, :position, :key, :name, :look, :reference)""",
                params("film", filmId).addValue("id", place.id()).addValue("position", place.position())
                        .addValue("key", place.key()).addValue("name", place.name())
                        .addValue("look", place.look()).addValue("reference", place.referenceId())));
        layout.scenes().forEach(scene -> jdbc.update("""
                INSERT INTO film_scene (id, film_id, position, place_id, seconds, time_of_day, summary,
                                        picture_description, motion_description, character_ids, card_text)
                VALUES (:id, :film, :position, :place, :seconds, :time, :summary, :picture, :motion,
                        CAST(:characters AS jsonb), :card)""",
                params("film", filmId).addValue("id", scene.id()).addValue("position", scene.position())
                        .addValue("place", scene.placeId()).addValue("seconds", scene.seconds())
                        .addValue("time", scene.timeOfDay()).addValue("summary", scene.summary())
                        .addValue("picture", scene.picture()).addValue("motion", scene.motion())
                        .addValue("characters", JSON.writeValueAsString(scene.characterIds()))
                        .addValue("card", scene.cardText())));
        layout.lines().forEach(line -> jdbc.update("""
                INSERT INTO film_line (id, film_id, scene_id, position, speaker_id, words, manner)
                VALUES (:id, :film, :scene, :position, :speaker, :words, :manner)""",
                params("film", filmId).addValue("id", line.id()).addValue("scene", line.sceneId())
                        .addValue("position", line.position()).addValue("speaker", line.speakerId())
                        .addValue("words", line.words()).addValue("manner", line.manner())));
        return true;
    }

    /**
     * The script's title, or the first of its endings that no other film of the owner outside the Trash has; the title
     * itself when all are taken. The lock of the owner's names is held until the caller's transaction ends, so two
     * scripts with one title get two names; it is asked for before any film row is locked.
     */
    private String freeTitle(UUID filmId, String title) {
        UUID owner = jdbc.queryForList("SELECT owner_id FROM film WHERE id = :film", params("film", filmId),
                UUID.class).stream().findFirst().orElse(null);
        if (owner == null) {
            return title;
        }
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext(:key))", params("key", "film.title." + owner));
        List<String> names = FilmNames.candidates(title);
        List<String> taken = jdbc.queryForList("""
                SELECT title FROM film
                WHERE owner_id = :owner AND id <> :film AND deleted_at IS NULL AND title IN (:names)""",
                params("owner", owner).addValue("film", filmId).addValue("names", names), String.class);
        return names.stream().filter(name -> !taken.contains(name)).findFirst().orElse(title);
    }

    /**
     * Takes away the film's track when it cannot be had any more. {@code updated_at} stays: no press is judged by
     * the music.
     */
    public void dropMusic(UUID filmId, String musicTrack) {
        jdbc.update("UPDATE film SET music_track = NULL WHERE id = :film AND music_track = :music",
                params("film", filmId).addValue("music", musicTrack));
    }

    /** As {@link #dropMusic} for the member's own music. Its id stays: a purge still gives up the copy. */
    public void loseOwnMusic(UUID filmId) {
        jdbc.update("UPDATE film SET own_music_gone = TRUE WHERE id = :film AND own_music IS NOT NULL",
                params("film", filmId));
    }

    /** Marks a film whose script will not be written, only for the holder of the claim. */
    public boolean failScript(UUID filmId, UUID claim, String code, Instant now) {
        return jdbc.update("""
                UPDATE film SET script_state = 'failed', failure_code = :code, failed_at = :now, updated_at = :now,
                                moving = FALSE
                WHERE id = :film AND script_state = 'writing' AND writing_claim = :claim""",
                params("film", filmId).addValue("claim", claim).addValue("code", code)
                        .addValue("now", Timestamp.from(now))) == 1;
    }

    /**
     * Records the accepted shoot of the owner's written film, only while the film is as the press read it, at
     * {@code seenUpdatedAt}: false for any press after the first, and after a change of the storyboard.
     */
    public boolean markShootStarted(UUID ownerId, UUID filmId, long agreedCredits, Instant seenUpdatedAt,
            Instant now) {
        return jdbc.update("""
                UPDATE film SET shoot_agreed_credits = :credits, shoot_started_at = :now, updated_at = :now,
                                moving = TRUE, turn_since = NULL, turn_lane = NULL
                WHERE id = :film AND owner_id = :owner AND script_state = 'written' AND shoot_started_at IS NULL
                  AND updated_at = :seen AND deleted_at IS NULL""",
                params("film", filmId).addValue("owner", ownerId).addValue("credits", agreedCredits)
                        .addValue("seen", Timestamp.from(seenUpdatedAt)).addValue("now", Timestamp.from(now))) == 1;
    }

    /**
     * Stores a press on the storyboard, only while the film is as the press read it, at {@code seenUpdatedAt}, and
     * not shot: the total now agreed to, when given, and the wishes. False, with nothing stored, when the film or one
     * of the wished tries has changed meanwhile. A film that waits for its turn keeps its place.
     */
    @Transactional
    public boolean change(UUID filmId, Long totalCredits, Instant seenUpdatedAt, List<Wish> wishes, Instant now) {
        return storeChange(filmId, false, "ceiling_credits", totalCredits, seenUpdatedAt, wishes, now);
    }

    /** As {@link #change}, for a film whose shoot began: the shoot's total and start stay as they are. */
    @Transactional
    public boolean changeShot(UUID filmId, Long totalCredits, Instant seenUpdatedAt, List<Wish> wishes,
            Instant now) {
        return storeChange(filmId, true, "ceiling_credits", totalCredits, seenUpdatedAt, wishes, now);
    }

    /**
     * As {@link #changeShot}, for a press on the shoot itself: {@code totalCredits} is the shoot's total, and the
     * storyboard's stays. Of two presses decided on one reading only one is stored, so neither writes over the total
     * of the other.
     */
    @Transactional
    public boolean changeShoot(UUID filmId, long totalCredits, Instant seenUpdatedAt, List<Wish> wishes,
            Instant now) {
        return storeChange(filmId, true, "shoot_agreed_credits", totalCredits, seenUpdatedAt, wishes, now);
    }

    /** {@code total} is the column of the total that {@code totalCredits}, when given, replaces. */
    private boolean storeChange(UUID filmId, boolean shot, String total, Long totalCredits, Instant seenUpdatedAt,
            List<Wish> wishes, Instant now) {
        // The film row before the take rows, as in startTake.
        int rows = jdbc.update("UPDATE film SET " + total + " = COALESCE(CAST(:credits AS bigint), " + total + """
                ), updated_at = :now, moving = TRUE
                WHERE id = :film AND (shoot_started_at IS NOT NULL) = :shot AND updated_at = :seen
                  AND deleted_at IS NULL""",
                params("film", filmId).addValue("credits", totalCredits).addValue("shot", shot)
                        .addValue("seen", Timestamp.from(seenUpdatedAt)).addValue("now", Timestamp.from(now)));
        if (rows == 0 || mark(filmId, wishes) != wishes.size()) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return false;
        }
        return true;
    }

    /**
     * Records the total the owner agreed to for the storyboard ({@code shoot} false) or for the shoot, and sets the
     * film moving again. False for a film in the Trash, which keeps no agreement.
     */
    public boolean agree(UUID filmId, boolean shoot, long totalCredits, Instant now) {
        return jdbc.update("UPDATE film SET " + (shoot ? "shoot_agreed_credits" : "ceiling_credits") + " = :credits, "
                + "updated_at = :now, moving = TRUE, turn_since = NULL, turn_lane = NULL "
                + "WHERE id = :film AND deleted_at IS NULL",
                params("film", filmId).addValue("credits", totalCredits).addValue("now", Timestamp.from(now))) == 1;
    }

    /**
     * Stores the wish for the next try after these tries and sets the film moving; the try itself is taken by the
     * driver, under the limits. {@code totalCredits}, when given, is the total of the stage now agreed to. A try
     * already asked for, no longer as the press saw it or followed by a newer one stays as it is. Gives how many were marked.
     */
    @Transactional
    public int askAgain(UUID filmId, boolean shoot, Long totalCredits, List<Wish> wishes, Instant now) {
        // The film row before the take rows, as in startTake.
        boolean live = totalCredits != null ? agree(filmId, shoot, totalCredits, now)
                : jdbc.update("UPDATE film SET moving = TRUE, updated_at = :now "
                        + "WHERE id = :film AND deleted_at IS NULL",
                        params("film", filmId).addValue("now", Timestamp.from(now))) == 1;
        return live ? mark(filmId, wishes) : 0;
    }

    /**
     * Puts a succeeded try in use, only while the film is as the choice read it, at {@code seenUpdatedAt}; false, with
     * nothing stored, when it changed meanwhile. What is made or waits to be made of the item until now no longer comes
     * into use by itself, a try asked for later does. Starts nothing.
     */
    @Transactional
    public boolean choose(UUID filmId, UUID takeId, Instant seenUpdatedAt, Instant now) {
        MapSqlParameterSource of = params("film", filmId).addValue("take", takeId)
                .addValue("seen", Timestamp.from(seenUpdatedAt)).addValue("now", Timestamp.from(now));
        // The film row before the take rows, as in startTake, and touched: a press decided before decides again.
        boolean chosen = jdbc.update("UPDATE film SET updated_at = :now "
                + "WHERE id = :film AND updated_at = :seen AND deleted_at IS NULL", of) == 1
                // Only the newest try can still be followed by the one it is wished to be followed by.
                && jdbc.update("""
                        UPDATE film_take t SET chosen_over = CASE WHEN t.id = c.id THEN (
                            SELECT n.try_number + CASE WHEN n.again THEN 1 ELSE 0 END FROM film_take n
                            WHERE n.item_id = c.item_id AND n.item_kind = c.item_kind
                            ORDER BY n.try_number DESC LIMIT 1) END
                        FROM film_take c
                        WHERE c.id = :take AND c.film_id = :film AND c.status = 'succeeded'
                          AND t.item_id = c.item_id AND t.item_kind = c.item_kind""", of) > 0;
        if (!chosen) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }
        return chosen;
    }

    /**
     * Gives a card other words, only while the film is as the press read it, at {@code seenUpdatedAt}, and not shot;
     * false, with nothing stored, when it changed meanwhile. Starts nothing.
     */
    @Transactional
    public boolean rewriteCard(UUID filmId, UUID sceneId, String text, Instant seenUpdatedAt, Instant now) {
        MapSqlParameterSource of = params("film", filmId).addValue("scene", sceneId).addValue("text", text)
                .addValue("seen", Timestamp.from(seenUpdatedAt)).addValue("now", Timestamp.from(now));
        // The film row first, and touched: a shoot decided on the earlier words decides again.
        boolean stored = jdbc.update("UPDATE film SET updated_at = :now WHERE id = :film AND updated_at = :seen "
                + "AND shoot_started_at IS NULL AND deleted_at IS NULL", of) == 1
                && jdbc.update("UPDATE film_scene SET card_text = :text "
                        + "WHERE id = :scene AND film_id = :film AND card_text IS NOT NULL", of) == 1;
        if (!stored) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }
        return stored;
    }

    private int mark(UUID filmId, List<Wish> wishes) {
        // A choice also counts a try that waited then and was given up before it was made. The one asked for now gets
        // that number, and must come into use.
        wishes.forEach(wish -> jdbc.update("""
                UPDATE film_take c SET chosen_over = t.try_number FROM film_take t
                WHERE t.film_id = :film AND t.id = :take AND NOT t.again
                  AND c.item_id = t.item_id AND c.item_kind = t.item_kind AND c.chosen_over > t.try_number
                  AND NOT EXISTS (SELECT 1 FROM film_take n WHERE n.item_id = t.item_id
                                  AND n.item_kind = t.item_kind AND n.try_number > t.try_number)""",
                params("film", filmId).addValue("take", wish.takeId())));
        return wishes.stream().mapToInt(wish -> jdbc.update("""
                UPDATE film_take t SET again = TRUE, asked = CAST(:asked AS jsonb)
                WHERE t.film_id = :film AND t.id = :take AND t.status = :saw AND NOT t.again
                  AND NOT EXISTS (SELECT 1 FROM film_take n WHERE n.item_id = t.item_id
                                  AND n.item_kind = t.item_kind AND n.try_number > t.try_number)""",
                params("film", filmId).addValue("take", wish.takeId()).addValue("saw", stored(wish.saw()))
                        .addValue("asked", json(wish.asked())))).sum();
    }

    /** Sends a failed script back to the writer; false when it is not failed (any more). */
    public boolean rewriteScript(UUID filmId, Instant now) {
        return jdbc.update("""
                UPDATE film SET script_state = 'writing', writing_claim = NULL, writing_claimed_at = NULL,
                                script_attempts = 0, failure_code = NULL, failed_at = NULL, updated_at = :now, moving = TRUE
                WHERE id = :film AND script_state = 'failed' AND deleted_at IS NULL""",
                params("film", filmId).addValue("now", Timestamp.from(now))) == 1;
    }

    /**
     * The films the server still has something to do with, the longest unswept first, marked as swept at
     * {@code now}: those that move, and one at rest or in the Trash while a line of it is heard. {@code updated_at}
     * stays, so {@link #rest} still knows whether a press came in between.
     */
    public List<UUID> findMoving(int limit, Instant now) {
        return jdbc.queryForList("""
                UPDATE film SET swept_at = :now WHERE id IN (
                    SELECT id FROM film
                    WHERE id IN (SELECT id FROM film WHERE moving
                                 UNION SELECT film_id FROM film_line_hearing WHERE ended_at IS NULL)
                    ORDER BY swept_at NULLS FIRST, created_at LIMIT :limit)
                RETURNING id""",
                params("limit", limit).addValue("now", Timestamp.from(now)), UUID.class);
    }

    /**
     * Leaves the film to its owner, unless a press touched it after {@code seenUpdatedAt}, the value the caller
     * decided on, or a try of it is still to be read: another caller may have taken one meanwhile.
     */
    public void rest(UUID filmId, Instant seenUpdatedAt) {
        jdbc.update("""
                UPDATE film SET moving = FALSE, turn_since = NULL, turn_lane = NULL
                WHERE id = :film AND updated_at = :seen AND NOT EXISTS (
                    SELECT 1 FROM film_take t WHERE t.film_id = :film
                        AND (t.status IN ('starting', 'running') OR t.run_id IS NOT NULL AND t.finished_at IS NULL))""",
                params("film", filmId).addValue("seen", Timestamp.from(seenUpdatedAt)));
    }

    /**
     * As {@link #startTake} for a picture, a clip or a render of the finishing, under the limit of all films for its
     * kind of work: a clip counts with clips; a sheet, a place and a scene picture count together, and so do a join,
     * a mix and a finished cut. Empty when there is no place for this film,
     * which then keeps the time of its first refusal for that kind of work. Free places are kept for the films that
     * wait longer for the same kind and asked within the last minute; a film that gets one waits no more. The count
     * and the insert run under one lock, so callers at the same moment cannot pass the limit together.
     */
    @Transactional
    public Optional<UUID> takeTurn(UUID filmId, FilmTake.Kind kind, UUID itemId, int tryNumber, FilmTake.With with,
            int atOnce, Instant now) {
        Lane work = Lane.of(kind);
        String lane = work.name;
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext(:key))", params("key", "film." + lane));
        // updated_at stays: rest() compares it.
        Timestamp mine = jdbc.queryForList("""
                UPDATE film SET turn_since = CASE WHEN turn_lane = :lane
                                                  THEN COALESCE(turn_since, CAST(:now AS timestamptz))
                                                  ELSE CAST(:now AS timestamptz) END,
                                turn_lane = :lane, turn_asked_at = :now
                WHERE id = :film AND deleted_at IS NULL RETURNING turn_since""",
                params("film", filmId).addValue("lane", lane).addValue("now", Timestamp.from(now)), Timestamp.class)
                .stream().findFirst().orElse(null);
        // A film in the Trash asks for no place.
        if (mine == null) {
            return Optional.empty();
        }
        int ahead = jdbc.queryForObject("""
                SELECT count(*) FROM film
                WHERE moving AND id <> :film AND turn_lane = :lane
                  AND turn_asked_at > :asked AND (turn_since, id) < (:mine, :film)""",
                params("film", filmId).addValue("lane", lane).addValue("mine", mine)
                        .addValue("asked", Timestamp.from(now.minus(TURN_KEPT_FOR))),
                Integer.class);
        int open = jdbc.queryForObject("""
                SELECT count(*) FROM film_take WHERE item_kind IN (:kinds)
                  AND (status = 'running' AND created_at > :running
                       OR status = 'starting' AND created_at > :starting)""",
                params("kinds", work.kinds)
                        .addValue("running", Timestamp.from(now.minus(RUNNING_COUNTED_FOR)))
                        .addValue("starting", Timestamp.from(now.minus(STARTING_COUNTED_FOR))),
                Integer.class);
        if (open + ahead >= atOnce) {
            return Optional.empty();
        }
        Optional<UUID> taken = startTake(filmId, kind, itemId, tryNumber, with, now);
        if (taken.isPresent()) {
            jdbc.update("UPDATE film SET turn_since = NULL, turn_lane = NULL WHERE id = :film",
                    params("film", filmId));
        }
        return taken;
    }

    /** What came of a counted start: {@code SKIPPED} when there was nothing left to start. */
    public enum ScriptStart {
        STARTED, SKIPPED, AT_ONCE, PER_DAY
    }

    /**
     * As {@link #insert}, counted against the owner's scripts of {@code day} and refused while {@code atOnce} of
     * their scripts are being written. Nothing is counted unless the film is made.
     */
    @Transactional
    public ScriptStart insertCounted(Film.New film, LocalDate day, int atOnce, int perDay) {
        // The key is looked up after the count: its row lock has made the owner's other starts wait.
        if (!countScript(film.ownerId(), day, perDay)) {
            return findIdByRequestKey(film.ownerId(), film.requestKey()).isPresent()
                    ? ScriptStart.SKIPPED : ScriptStart.PER_DAY;
        }
        if (findIdByRequestKey(film.ownerId(), film.requestKey()).isPresent()) {
            return uncounted(ScriptStart.SKIPPED);
        }
        if (beingWritten(film.ownerId(), film.id()) >= atOnce) {
            return uncounted(ScriptStart.AT_ONCE);
        }
        return insert(film) ? ScriptStart.STARTED : uncounted(ScriptStart.SKIPPED);
    }

    /** As {@link #rewriteScript} for the owner's film, under the same limits as {@link #insertCounted}. */
    @Transactional
    public ScriptStart rewriteCounted(UUID ownerId, UUID filmId, LocalDate day, int atOnce, int perDay,
            Instant now) {
        if (!countScript(ownerId, day, perDay)) {
            return find(filmId).filter(film -> film.scriptState() == Film.ScriptState.FAILED).isPresent()
                    ? ScriptStart.PER_DAY : ScriptStart.SKIPPED;
        }
        if (beingWritten(ownerId, filmId) >= atOnce) {
            return uncounted(ScriptStart.AT_ONCE);
        }
        return rewriteScript(filmId, now) ? ScriptStart.STARTED : uncounted(ScriptStart.SKIPPED);
    }

    /** What one more script of the owner would get now. Counts and locks nothing, so a start still has to be counted. */
    public ScriptStart scriptRoom(UUID ownerId, LocalDate day, int atOnce, int perDay) {
        int asked = jdbc.queryForList("SELECT count FROM film_script_usage WHERE owner_id = :owner AND day = :day",
                params("owner", ownerId).addValue("day", day), Integer.class).stream().findFirst().orElse(0);
        if (asked >= perDay) {
            return ScriptStart.PER_DAY;
        }
        return beingWritten(ownerId, new UUID(0, 0)) >= atOnce ? ScriptStart.AT_ONCE : ScriptStart.STARTED;
    }

    private boolean countScript(UUID ownerId, LocalDate day, int perDay) {
        return jdbc.update("""
                INSERT INTO film_script_usage (owner_id, day, count) VALUES (:owner, :day, 1)
                ON CONFLICT (owner_id, day) DO UPDATE SET count = film_script_usage.count + 1
                WHERE film_script_usage.count < :limit""",
                params("owner", ownerId).addValue("day", day).addValue("limit", perDay)) == 1;
    }

    private int beingWritten(UUID ownerId, UUID exceptFilm) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM film WHERE owner_id = :owner AND script_state = 'writing' AND id <> :film",
                params("owner", ownerId).addValue("film", exceptFilm), Integer.class);
    }

    private static ScriptStart uncounted(ScriptStart why) {
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        return why;
    }

    /**
     * The owner's films that may be waiting for {@code runId}: a try or the hearing of a line holds it, or one was
     * taken and its run not stored yet.
     */
    public List<UUID> findAwaiting(UUID ownerId, UUID runId) {
        return jdbc.queryForList("""
                SELECT f.id FROM film_take t JOIN film f ON f.id = t.film_id
                WHERE f.owner_id = :owner AND t.finished_at IS NULL AND (t.run_id = :run OR t.run_id IS NULL)
                UNION
                SELECT f.id FROM film_line_hearing h JOIN film f ON f.id = h.film_id
                WHERE f.owner_id = :owner AND h.ended_at IS NULL AND (h.run_id = :run OR h.run_id IS NULL)""",
                params("owner", ownerId).addValue("run", runId), UUID.class);
    }

    /**
     * Takes try number {@code tryNumber} of an item, to be made with {@code with}, and gives the take's id. Empty when
     * somebody else has that number, another try of the item is still open or something it is made from is being
     * replaced, and then nothing changes.
     * <p>
     * The film row is written first: a {@link #rest} at the same moment then waits for this try and sees the row
     * changed, which its own look at the tries, made before the wait, would not show. Film row before take row
     * everywhere, so no two writers wait for each other.
     */
    @Transactional
    public Optional<UUID> startTake(UUID filmId, FilmTake.Kind kind, UUID itemId, int tryNumber, FilmTake.With with,
            Instant now) {
        boolean live = jdbc.update("UPDATE film SET moving = TRUE, updated_at = :now "
                + "WHERE id = :film AND deleted_at IS NULL",
                params("film", filmId).addValue("now", Timestamp.from(now))) == 1;
        // Asked behind the film row: a press or a deletion stored while the caller decided is seen here.
        Optional<UUID> taken = !live || sourceChanging(filmId, kind, itemId) ? Optional.empty()
                : insertTake(filmId, kind, itemId, tryNumber, with, now);
        if (taken.isEmpty()) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }
        return taken;
    }

    /**
     * Whether something the item is made from is being made or is wished to be made again: the sheets and place of a
     * scene picture, the picture of a clip, the lines of the voice track, the clips and the pictures of the cards of
     * the join, for the mix its join, its voice track and the lines under that, and for the finished film its mix, or
     * the voice track and the shots of a film without one.
     */
    private boolean sourceChanging(UUID filmId, FilmTake.Kind kind, UUID itemId) {
        String source = switch (kind) {
            case CLIP -> "src.item_kind = 'picture' AND src.item_id = :item";
            case PICTURE -> """
                    EXISTS (SELECT 1 FROM film_scene s WHERE s.id = :item AND s.film_id = :film
                        AND (src.item_kind = 'place' AND src.item_id = s.place_id
                             OR src.item_kind = 'character' AND jsonb_exists(s.character_ids, src.item_id::text)))""";
            case TRACK -> "src.item_kind = 'line'";
            case JOIN -> "src.item_kind = 'clip' OR " + CARD_PICTURE;
            case MIX -> "src.item_kind IN ('line', 'track', 'join')";
            case CUT -> "src.item_kind IN ('mix', 'track', 'clip') OR " + CARD_PICTURE;
            case CHARACTER, PLACE, LINE -> null;
        };
        if (source == null) {
            return false;
        }
        return jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM film_take src WHERE src.film_id = :film "
                + "AND (src.again OR src.status IN ('starting', 'running')) "
                + "AND NOT EXISTS (SELECT 1 FROM film_take n WHERE n.item_id = src.item_id "
                + "AND n.item_kind = src.item_kind AND n.try_number > src.try_number) AND (" + source + "))",
                params("film", filmId).addValue("item", itemId), Boolean.class);
    }

    private Optional<UUID> insertTake(UUID filmId, FilmTake.Kind kind, UUID itemId, int tryNumber,
            FilmTake.With with, Instant now) {
        UUID id = UUID.randomUUID();
        int rows = jdbc.update("""
                INSERT INTO film_take (id, film_id, item_kind, item_id, try_number, status, made_with, created_at)
                VALUES (:take, :film, :kind, :item, :try, 'starting', CAST(:with AS jsonb), :now)
                ON CONFLICT DO NOTHING""",
                params("film", filmId).addValue("take", id).addValue("kind", stored(kind)).addValue("item", itemId)
                        .addValue("try", tryNumber).addValue("with", json(with))
                        .addValue("now", Timestamp.from(now)));
        return rows == 1 ? Optional.of(id) : Optional.empty();
    }

    /**
     * Records the run of a try, also of one given up while its start was still under way: a run that exists is paid
     * for, so the try is settled from it. Such a try is open again, unless a newer try of the item is open; then it
     * stays failed and unfinished until its run has ended. False when the try already has a run.
     */
    public boolean takeRunning(UUID takeId, UUID runId, Instant now) {
        try {
            return recordRun(takeId, runId, now);
        } catch (DuplicateKeyException newerTryTakenMeanwhile) {
            return recordRun(takeId, runId, now);
        }
    }

    private boolean recordRun(UUID takeId, UUID runId, Instant now) {
        MapSqlParameterSource of = params("take", takeId).addValue("run", runId).addValue("now", Timestamp.from(now));
        int rows = jdbc.update("""
                UPDATE film_take t SET run_id = :run, finished_at = NULL, credits = NULL, again = FALSE,
                    asked = NULL,
                    status = CASE WHEN EXISTS (
                        SELECT 1 FROM film_take o WHERE o.item_id = t.item_id AND o.item_kind = t.item_kind
                            AND o.id <> t.id AND o.status IN ('starting', 'running'))
                        THEN 'failed' ELSE 'running' END
                WHERE t.id = :take AND t.run_id IS NULL AND t.status IN ('starting', 'failed')""", of);
        if (rows == 1) {
            // A film that came to rest on the given-up try is moved again.
            jdbc.update("UPDATE film SET moving = TRUE, updated_at = :now "
                    + "WHERE id = (SELECT film_id FROM film_take WHERE id = :take)", of);
        }
        return rows == 1;
    }

    /** Gives up a try that has no run; false when it has one or has ended. */
    @Transactional
    public boolean failStart(UUID takeId, String code, Instant now) {
        lockFilmToGiveUp(takeId, code, now);
        boolean failed = jdbc.update("""
                UPDATE film_take SET status = 'failed', failure_code = :code, credits = 0, finished_at = :now
                WHERE id = :take AND status = 'starting'""",
                params("take", takeId).addValue("code", code).addValue("now", Timestamp.from(now))) == 1;
        if (failed) {
            giveUpChanges(takeId, code);
        }
        return failed;
    }

    /** Ends an open try, or one whose run was recorded after it was given up; false when it had already ended. */
    @Transactional
    public boolean settleTake(UUID takeId, FilmTake.Settled end, Instant now) {
        lockFilmToGiveUp(takeId, end.failureCode(), now);
        FilmTake.Output output = end.output();
        boolean settled = jdbc.update("""
                UPDATE film_take SET status = :status, failure_code = :code, failure_message = :message,
                                     output_bucket = :bucket, output_key = :key, output_mime = :mime,
                                     duration_ms = :duration, credits = :credits, finished_at = :now, again = FALSE,
                                     asked = NULL
                WHERE id = :take AND (status IN ('starting', 'running')
                                      OR run_id IS NOT NULL AND finished_at IS NULL)""",
                params("take", takeId).addValue("status", stored(end.status())).addValue("code", end.failureCode())
                        .addValue("message", end.failureMessage())
                        .addValue("bucket", output == null ? null : output.bucket())
                        .addValue("key", output == null ? null : output.objectKey())
                        .addValue("mime", output == null ? null : output.mime())
                        .addValue("duration", end.durationMs()).addValue("credits", end.credits())
                        .addValue("now", Timestamp.from(now))) == 1;
        if (settled) {
            giveUpChanges(takeId, end.failureCode());
        }
        return settled;
    }

    /**
     * Before a failed end that may drop wishes writes take rows: the film row first, and touched, so that a press
     * decided before it decides again. That is an end that stops the film, or one of a sheet, a place or a step of the
     * finishing.
     */
    private void lockFilmToGiveUp(UUID takeId, String code, Instant now) {
        if (code != null) {
            jdbc.update("UPDATE film SET updated_at = :now WHERE id = (SELECT film_id FROM film_take "
                    + "WHERE id = :take AND (:stop OR item_kind IN ('character', 'place', " + FINISHING_KINDS + ")))",
                    params("take", takeId).addValue("stop", FilmSituation.stopCode(code))
                            .addValue("now", Timestamp.from(now)));
        }
    }

    /**
     * After a failed end. A sheet or place that keeps an earlier picture takes the wishes of the scene pictures that
     * show it with it: none of them is drawn from the sheet it was to replace. A step of the finishing takes the wishes
     * of the steps that have a result with it, so that no later one is made, and paid, from the step it was to
     * replace: the film keeps its earlier cut. After a stop, the changes still wished for items that have a result are
     * dropped: those items keep their result, and none of them is started only to fail the same way.
     */
    private void giveUpChanges(UUID takeId, String code) {
        if (code != null) {
            jdbc.update("""
                    UPDATE film_take p SET again = FALSE, asked = NULL
                    FROM film_take m, film_scene s
                    WHERE m.id = :take AND m.item_kind IN ('character', 'place') AND p.film_id = m.film_id
                      AND p.item_kind = 'picture' AND p.again AND s.id = p.item_id AND s.film_id = m.film_id
                      AND (s.place_id = m.item_id OR jsonb_exists(s.character_ids, m.item_id::text))
                      AND NOT EXISTS (SELECT 1 FROM film_take n WHERE n.item_id = m.item_id
                                      AND n.item_kind = m.item_kind AND n.try_number > m.try_number)
                      AND EXISTS (SELECT 1 FROM film_take r WHERE r.item_id = m.item_id
                                  AND r.item_kind = m.item_kind AND r.status = 'succeeded')""",
                    params("take", takeId));
            jdbc.update("UPDATE film_take t SET again = FALSE, asked = NULL FROM film_take m "
                    + "WHERE m.id = :take AND m.item_kind IN (" + FINISHING_KINDS + ") AND t.film_id = m.film_id "
                    + "AND t.item_kind IN (" + FINISHING_KINDS + ") AND t.again "
                    + "AND NOT EXISTS (SELECT 1 FROM film_take n WHERE n.item_id = m.item_id "
                    + "AND n.item_kind = m.item_kind AND n.try_number > m.try_number) "
                    + "AND EXISTS (SELECT 1 FROM film_take r WHERE r.item_id = t.item_id "
                    + "AND r.item_kind = t.item_kind AND r.status = 'succeeded')",
                    params("take", takeId));
        }
        if (FilmSituation.stopCode(code)) {
            jdbc.update("""
                    UPDATE film_take t SET again = FALSE, asked = NULL
                    WHERE t.film_id = (SELECT film_id FROM film_take WHERE id = :take) AND t.again
                      AND EXISTS (SELECT 1 FROM film_take m WHERE m.item_id = t.item_id
                                  AND m.item_kind = t.item_kind AND m.status = 'succeeded')""",
                    params("take", takeId));
        }
    }

    private static String json(FilmTake.With with) {
        return with == null ? null : JSON.writeValueAsString(with);
    }

    private static FilmTake.With with(String json) {
        return json == null ? null : JSON.readValue(json, FilmTake.With.class);
    }

    /** Words that cannot be read are as good as none heard: they must not keep the film from being read. */
    private static List<LineHearing.Word> heard(String json) {
        try {
            return json == null ? null : Arrays.asList(JSON.readValue(json, LineHearing.Word[].class));
        } catch (JacksonException unreadable) {
            return null;
        }
    }

    /**
     * Findings that cannot be read, such as one a newer server knows, are no result, and never a clear one. The clip
     * has its result all the same, so it reads as one that cannot be asked for again.
     */
    private static SceneCheck check(ResultSet rs) throws SQLException {
        String stored = rs.getString("findings");
        List<SceneCheck.Finding> findings = findings(stored);
        return new SceneCheck(rs.getObject("take_id", UUID.class), instant(rs, "asked_at"),
                stored != null && findings == null ? SceneCheck.MOST_ASKS : rs.getInt("asks"),
                rs.getObject("run_id", UUID.class), instant(rs, "claimed_at"), rs.getInt("claims"),
                instant(rs, "ended_at"), findings);
    }

    private static List<SceneCheck.Finding> findings(String json) {
        if (json == null) {
            return null;
        }
        try {
            List<SceneCheck.Finding> findings = Arrays.asList(JSON.readValue(json, SceneCheck.Finding[].class));
            return findings.contains(null) ? null : findings;
        } catch (JacksonException unreadable) {
            return null;
        }
    }

    private static MapSqlParameterSource params(String name, Object value) {
        return new MapSqlParameterSource(name, value);
    }

    private static String stored(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static List<String> strings(String json) {
        return json == null ? List.of() : Arrays.asList(JSON.readValue(json, String[].class));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp stored = rs.getTimestamp(column);
        return stored == null ? null : stored.toInstant();
    }
}
