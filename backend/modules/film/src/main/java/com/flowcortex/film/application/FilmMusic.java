package com.flowcortex.film.application;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.flowcortex.film.domain.ScriptRules;
import com.flowcortex.media.api.MediaJob;
import com.flowcortex.media.api.MediaJobs;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The product's own music set, listed in {@code film/music-tracks.json}; the sounds lie in the store. The list is
 * reviewed like code, and an entry that does not say where its track came from stops the startup.
 */
@Component
class FilmMusic {

    private static final String LIST = "film/music-tracks.json";
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private static final Pattern ID = Pattern.compile("[a-z0-9-]{1,64}");

    /** An entry: the record the track was made with, plus {@code key}, where its file lies in the store. */
    record Track(String id, String mood, double seconds, String file, String sha256, long bytes,
            @JsonProperty("model_id") String modelId, @JsonProperty("model_revision") String modelRevision,
            @JsonProperty("code_commit") String codeCommit, String licence, String date, long seed,
            String description, String key) {
    }

    /** In the order of their ids, so that the order of the file chooses nothing. */
    private final List<Track> tracks;

    @Autowired
    FilmMusic() {
        this(shipped());
    }

    FilmMusic(String list) {
        List<Track> read = List.of(JSON.readValue(list, Track[].class));
        Set<String> ids = new HashSet<>();
        for (Track track : read) {
            require(track.id() != null && ID.matcher(track.id()).matches() && ids.add(track.id()), track, "id");
            require(ScriptRules.MOODS.contains(track.mood()), track, "mood");
            require(track.key() != null && MediaJob.isBelow(MediaJobs.STOCK_SOUND_PREFIX, track.key()), track,
                    "key");
            require(track.seconds() > 0, track, "seconds");
            require(track.bytes() > 0, track, "bytes");
            require(said(track.file()), track, "file");
            require(said(track.sha256()), track, "sha256");
            require(said(track.modelId()), track, "model_id");
            require(said(track.modelRevision()), track, "model_revision");
            require(said(track.codeCommit()), track, "code_commit");
            require(said(track.licence()), track, "licence");
            require(said(track.date()), track, "date");
            require(said(track.description()), track, "description");
        }
        this.tracks = read.stream().sorted(Comparator.comparing(Track::id)).toList();
    }

    /**
     * The id of the film's track among those of {@code mood}, or {@code null} when the set has none. Asked once: the
     * film keeps the answer, so that a set that grows later changes no film.
     */
    String choose(String mood, UUID filmId) {
        List<Track> of = tracks.stream().filter(track -> track.mood().equals(mood)).toList();
        return of.isEmpty() ? null : of.get(Math.floorMod(filmId.hashCode(), of.size())).id();
    }

    /** Empty for {@code null} and for a track no longer in the set. */
    Optional<Track> find(String id) {
        return tracks.stream().filter(track -> track.id().equals(id)).findFirst();
    }

    private static boolean said(String value) {
        return value != null && !value.isBlank();
    }

    private static void require(boolean holds, Track track, String field) {
        if (!holds) {
            throw new IllegalArgumentException("Music track " + track.id() + " in " + LIST + " has no usable "
                    + field);
        }
    }

    private static String shipped() {
        try (InputStream in = new ClassPathResource(LIST).getInputStream()) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
