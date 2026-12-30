package com.flowcortex.film.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.film.domain.LineCheck.State;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LineHearingTest {

    private static final FilmTake.With SAID = new FilmTake.With("Bà làm đèn cho cháu đây.", "v1", null);

    private final Films film = new Films();

    private State check() {
        return check(Duration.ZERO);
    }

    private State check(Duration later) {
        return LineHearing.check(film.content(), film.line, true, film.now.plus(later));
    }

    @Test
    void theSoundInUseOfEachLineIsHeardOnce() {
        film.storyboard();
        FilmTake first = film.sound(film.line);
        assertThat(LineHearing.toHear(film.content(), film.now)).containsExactly(first, film.sound(film.told));

        film.hearing(film.line, Films.NOW);
        film.heardAs(film.told, "trời tối");
        assertThat(LineHearing.toHear(film.content(), film.now)).isEmpty();

        FilmTake again = film.readAgain(film.line);
        assertThat(LineHearing.toHear(film.content(), film.now)).containsExactly(again);
    }

    @Test
    void aSoundThatIsBeingReplacedOrHasNoLengthIsNotHeard() {
        film.storyboard();
        film.wished(FilmTake.Kind.LINE, film.line.id());
        assertThat(LineHearing.toHear(film.content(), film.now)).containsExactly(film.sound(film.told));

        film.takes.removeIf(take -> take.kind() == FilmTake.Kind.LINE);
        film.take(FilmTake.Kind.LINE, film.told.id(), 1, FilmTake.Status.SUCCEEDED, 10L, null);
        assertThat(LineHearing.toHear(film.content(), film.now)).isEmpty();
        assertThat(check()).as("a line without a sound says nothing").isNull();
        assertThat(LineHearing.check(film.content(), film.told, true, film.now)).as("a sound without a length")
                .isNull();
    }

    @Test
    void aRewrittenLineIsHeardAgainAndJudgedByItsNewWords() {
        film.storyboard();
        film.with(film.sound(film.line), SAID, false, null);
        film.heardAs(film.line, "bà làm đèn cho cháu đây");
        film.heardAs(film.told, "trời tối");
        assertThat(check()).isEqualTo(State.GOOD);

        FilmTake rewritten = film.with(film.readAgain(film.line),
                new FilmTake.With("Trăng lên rồi, mình về nhà nhé.", "v1", null), false, null);

        assertThat(LineHearing.toHear(film.content(), film.now)).containsExactly(rewritten);
        film.heardAs(film.line, "trăng lên rồi mình về nhà nhé");
        assertThat(check()).isEqualTo(State.GOOD);
        film.heardAs(film.line, "bà làm đèn cho cháu đây");
        assertThat(check()).as("the earlier words").isEqualTo(State.UNKNOWN);
    }

    @Test
    void nothingIsHeardInTheTrash() {
        film.storyboard();
        film.deletedAt = Films.NOW;

        assertThat(LineHearing.toHear(film.content(), film.now)).isEmpty();
    }

    @Test
    void ofAFinishedFilmOnlyALineReadAfterThatIsHeardAndTheOthersSayNothing() {
        film.finished();
        assertThat(LineHearing.toHear(film.content(), film.now)).isEmpty();
        assertThat(check()).isNull();

        FilmTake again = film.readAgain(film.told);
        // The rebuild plays it, and it is heard all the same.
        film.step(FilmTake.Kind.TRACK);
        film.step(FilmTake.Kind.CUT);

        assertThat(LineHearing.toHear(film.content(), film.now)).containsExactly(again);
        assertThat(check()).isNull();
    }

    @Test
    void aFilmPutTogetherWhileItsLinesWereHeardHasTheOthersHeardToo() {
        film.finished();
        film.hearing(film.line, Films.NOW.minusSeconds(1));

        assertThat(LineHearing.toHear(film.content(), film.now)).containsExactly(film.sound(film.told));
    }

    @Test
    void aSoundThatWaitedTenMinutesIsGivenUpWhenNobodyHeardTheOnesBeforeIt() {
        film.storyboard();
        Instant later = Films.NOW.plus(Duration.ofMinutes(10)).plusSeconds(1);
        film.heardAs(film.line, "dạ");
        assertThat(LineHearing.toHear(film.content(), later)).as("the others are heard")
                .containsExactly(film.sound(film.told));

        LineHearing open = film.hearing(film.line, Films.NOW);
        assertThat(LineHearing.toHear(film.content(), later)).isEmpty();
        assertThat(LineHearing.check(film.content(), film.told, true, later)).isEqualTo(State.UNKNOWN);

        film.heard(new LineHearing(open.takeId(), open.runId(), Films.NOW, later, LineHearing.TOO_LATE, null));
        assertThat(LineHearing.toHear(film.content(), later)).isEmpty();
        assertThat(LineHearing.check(film.content(), film.told, true, later)).isEqualTo(State.UNKNOWN);

        film.now = later;
        FilmTake again = film.readAgain(film.told);
        assertThat(LineHearing.toHear(film.content(), film.now)).as("a new sound is tried").containsExactly(again);
    }

    @Test
    void aSoundSaysThatItIsHeardUntilTenMinutesHavePassed() {
        film.storyboard();
        film.hearing(film.line, Films.NOW);

        assertThat(check()).isEqualTo(State.HEARING);
        assertThat(check(Duration.ofMinutes(10))).isEqualTo(State.HEARING);
        assertThat(check(Duration.ofMinutes(10).plusSeconds(1))).isEqualTo(State.UNKNOWN);
    }

    @Test
    void aJustMadeSoundSaysThatItIsHeardAndAnOldOneNobodyHearsSaysNothing() {
        film.storyboard();

        assertThat(check()).isEqualTo(State.HEARING);
        assertThat(LineHearing.check(film.content(), film.line, false, Films.NOW)).as("switched off").isNull();
        assertThat(check(Duration.ofMinutes(2))).isNull();

        film.hearing(film.told, Films.NOW.plusSeconds(60));
        assertThat(check(Duration.ofMinutes(2))).as("after the line before it").isEqualTo(State.HEARING);
    }

    @Test
    void theVerdictComparesWhatWasHeardWithTheWordsOfThatSound() {
        film.storyboard();
        film.with(film.sound(film.line), SAID, false, null);

        film.heardAs(film.line, "bà làm đèn cho cháu đây");
        assertThat(check()).isEqualTo(State.GOOD);
        film.heardAs(film.line, "bà làm đèn cho cháu đây nhé con");
        assertThat(check()).isEqualTo(State.BAD);
        film.heardAs(film.line, "");
        assertThat(check()).isEqualTo(State.UNKNOWN);
        film.heard(new LineHearing(film.sound(film.line).id(), UUID.randomUUID(), Films.NOW, Films.NOW,
                "run_failed", null));
        assertThat(check()).isEqualTo(State.UNKNOWN);
    }

    @Test
    void whileALineIsReadAgainItSaysNothingAndAFailedReadingBringsTheOldVerdictBack() {
        film.storyboard();
        FilmTake sound = film.with(film.sound(film.line), SAID, false, null);
        film.heardAs(film.line, "làm đèn cho cháu");
        assertThat(check()).isEqualTo(State.BAD);

        film.with(sound, SAID, true, null);
        assertThat(check()).as("waits to be read").isNull();
        film.with(film.sound(film.line), SAID, false, null);
        FilmTake reading = film.take(FilmTake.Kind.LINE, film.line.id(), 2, FilmTake.Status.RUNNING, null, null);
        assertThat(check()).as("is read").isNull();

        film.takes.remove(reading);
        film.failed(FilmTake.Kind.LINE, film.line.id(), 2, "run_timeout", true, false);
        assertThat(check()).isEqualTo(State.BAD);

        film.take(FilmTake.Kind.LINE, film.line.id(), 3, FilmTake.Status.SUCCEEDED, 10L, 1500);
        assertThat(check()).as("the new sound").isEqualTo(State.HEARING);
    }

    @Test
    void aVerdictChangesNothingOfTheFilm() {
        film.finished();
        FilmSituation before = FilmSituation.of(film.content(), 0L, 0L, 0L);

        film.with(film.sound(film.line), SAID, false, null);
        film.heardAs(film.line, "làm đèn cho cháu");
        film.hearing(film.told, Films.NOW);

        assertThat(check()).isEqualTo(State.BAD);
        assertThat(FilmSituation.of(film.content(), 0L, 0L, 0L)).isEqualTo(before);
        assertThat(FilmSituation.toBuild(film.content())).isEmpty();
    }

    @Test
    void noHeardWordIsPrinted() {
        film.storyboard();

        assertThat(film.heardAs(film.line, "bí mật").toString()).doesNotContain("bí", "mật");
    }
}
