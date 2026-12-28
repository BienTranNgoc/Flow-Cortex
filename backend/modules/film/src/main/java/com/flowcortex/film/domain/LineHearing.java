package com.flowcortex.film.domain;

import com.flowcortex.film.domain.FilmSituation.Item;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What a recogniser heard in the sound of one line. It belongs to that sound for good: a sound never changes, and a
 * line read again has another one. It is no try of the film: nothing a film makes, offers or costs asks for it.
 *
 * @param takeId      the try that made the sound
 * @param endedAt     {@code null} while the sound is being heard
 * @param failureCode why it was not heard, or {@code null}
 * @param heard       the words in time order, maybe none; {@code null} until and unless it was heard
 */
public record LineHearing(UUID takeId, UUID runId, Instant startedAt, Instant endedAt, String failureCode,
        List<Word> heard) {

    /** How many sounds of one film are heard at once. */
    public static final int AT_ONCE = 3;
    /** A sound not heard for longer than this is not checked. */
    static final Duration GIVEN_UP = Duration.ofMinutes(10);
    /** The code of a hearing that ended because nobody heard the sound in time. */
    public static final String TOO_LATE = "not_heard_in_time";
    /** How long after the last thing that happened a sound to be heard is shown as being heard. */
    private static final Duration SOON = Duration.ofMinutes(1);

    /** A heard word and its place in the sound. */
    public record Word(String word, int startMs, int endMs) {

        /** Without the word, so that no log line holds it. */
        @Override
        public String toString() {
            return "Word[startMs=" + startMs + ", endMs=" + endMs + "]";
        }
    }

    public boolean open() {
        return endedAt == null;
    }

    public boolean late(Instant now) {
        return startedAt.plus(GIVEN_UP).isBefore(now);
    }

    /** The sounds to be heard next, in the order of the lines. */
    public static List<FilmTake> toHear(Film.Content content, Instant now) {
        return content.lines().stream().flatMap(line -> toHear(content, line).stream())
                .filter(sound -> !givenUp(content, sound, now)).toList();
    }

    /**
     * Whether nobody hears the sounds of the film and this one has waited as long as a hearing may take. Without
     * this a film of many lines would try them three by three, ten minutes each.
     */
    private static boolean givenUp(Film.Content content, FilmTake sound, Instant now) {
        return sound.finishedAt().plus(GIVEN_UP).isBefore(now) && content.hearings().stream()
                .anyMatch(other -> other.open() ? other.late(now) : TOO_LATE.equals(other.failureCode()));
    }

    /**
     * The sound in use of a line, unless it was or is being heard or is being replaced. Of a film that was put
     * together before any of its lines was heard only a sound made after that: the others are in it already.
     */
    private static Optional<FilmTake> toHear(Film.Content content, Film.Line line) {
        Item item = new Item(FilmTake.Kind.LINE, line.id());
        if (content.film().deletedAt() != null || FilmSituation.changing(content, item)) {
            return Optional.empty();
        }
        Optional<Instant> finished = content.takes().stream()
                .filter(take -> take.kind() == FilmTake.Kind.CUT && take.status() == FilmTake.Status.SUCCEEDED)
                .map(FilmTake::finishedAt)
                .min(Instant::compareTo);
        return FilmSituation.result(content, item)
                .filter(sound -> sound.durationMs() != null && of(content, sound).isEmpty())
                .filter(sound -> finished.isEmpty() || sound.createdAt().isAfter(finished.get())
                        || content.hearings().stream()
                                .anyMatch(other -> other.startedAt().isBefore(finished.get())));
    }

    /** What is told of a line's sound in use, or {@code null} when there is nothing to tell. */
    public static LineCheck.State check(Film.Content content, Film.Line line, boolean hearing, Instant now) {
        Item item = new Item(FilmTake.Kind.LINE, line.id());
        FilmTake sound = FilmSituation.result(content, item).orElse(null);
        if (sound == null || FilmSituation.changing(content, item)) {
            return null;
        }
        LineHearing found = of(content, sound).orElse(null);
        if (found == null) {
            if (!hearing || toHear(content, line).isEmpty()) {
                return null;
            }
            return givenUp(content, sound, now) ? LineCheck.State.UNKNOWN
                    : underWay(content, sound, now) ? LineCheck.State.HEARING : null;
        }
        if (found.open()) {
            return found.late(now) ? LineCheck.State.UNKNOWN : LineCheck.State.HEARING;
        }
        if (found.heard() == null) {
            return LineCheck.State.UNKNOWN;
        }
        String words = sound.madeWith() == null ? line.words() : sound.madeWith().words();
        return LineCheck.of(words, found.heard().stream().map(Word::word).collect(Collectors.joining(" ")),
                language(content)).state();
    }

    /**
     * Whether the server is about to start hearing the sound: it was just made, or others of the film are heard before
     * it. Bounded in time, so that a film at rest does not say so for ever.
     */
    private static boolean underWay(Film.Content content, FilmTake sound, Instant now) {
        return sound.finishedAt().plus(SOON).isAfter(now) || content.hearings().stream()
                .anyMatch(other -> other.open() ? !other.late(now) : other.endedAt().plus(SOON).isAfter(now));
    }

    private static Optional<LineHearing> of(Film.Content content, FilmTake sound) {
        return content.hearings().stream().filter(hearing -> hearing.takeId().equals(sound.id())).findFirst();
    }

    /** The language of all lines of the film, also of the words they had before. */
    public static LineCheck.Language language(Film.Content content) {
        return LineCheck.Language.of(Stream.concat(
                        content.lines().stream().map(Film.Line::words),
                        content.takes().stream().map(FilmTake::madeWith).filter(Objects::nonNull)
                                .map(FilmTake.With::words).filter(Objects::nonNull))
                .toList());
    }
}
