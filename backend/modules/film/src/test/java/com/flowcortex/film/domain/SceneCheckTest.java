package com.flowcortex.film.domain;

import static com.flowcortex.film.domain.SceneCheck.Finding.DRAWN_TEXT;
import static com.flowcortex.film.domain.SceneCheck.Finding.EXTRA_PEOPLE;
import static com.flowcortex.film.domain.SceneCheck.Finding.PANELS_OR_CUT;
import static com.flowcortex.film.domain.SceneCheck.Finding.PHOTOREAL_PERSON;
import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.film.domain.SceneCheck.Answer;
import com.flowcortex.film.domain.SceneCheck.Finding;
import com.flowcortex.film.domain.SceneCheck.State;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class SceneCheckTest {

    private static final List<Finding> ASKED = List.of(EXTRA_PEOPLE, PANELS_OR_CUT, PHOTOREAL_PERSON, DRAWN_TEXT);
    private static final Answer UNREADABLE = new Answer(null, "judge_unreadable");
    private static final Instant LATE = Films.NOW.plus(Duration.ofMinutes(11));

    private final Films film = new Films().finished();

    private static String answer(boolean people, boolean panels, boolean photo, boolean text) {
        return "{\"seen\":[\"A girl\",\"A girl\"],\"framesReadable\":true,\"extraPeople\":" + people
                + ",\"panelsOrCut\":" + panels + ",\"photorealPerson\":" + photo + ",\"drawnText\":" + text + "}";
    }

    private static Answer found(Finding... findings) {
        return new Answer(List.of(findings), null);
    }

    @Test
    void everyCombinationOfAnswersGivesExactlyTheFindingsAnsweredWithYes() {
        for (int bits = 0; bits < 16; bits++) {
            int given = bits;
            List<Finding> expected = IntStream.range(0, 4).filter(i -> (given & 1 << i) != 0)
                    .mapToObj(ASKED::get).toList();

            assertThat(SceneCheck.read(answer((bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0, (bits & 8) != 0),
                    true)).as("answers %d", bits).isEqualTo(new Answer(expected, null));
        }
    }

    @Test
    void framesThatCannotBeMadeOutAreNeverClearButWhatWasSeenInThemCounts() {
        String dark = answer(false, false, false, false).replace("\"framesReadable\":true", "\"framesReadable\":false");

        assertThat(SceneCheck.read(dark, true)).isEqualTo(new Answer(null, "judge_unsure"));
        assertThat(SceneCheck.read(dark.replace("\"drawnText\":false", "\"drawnText\":true"), true))
                .isEqualTo(found(DRAWN_TEXT));
    }

    @Test
    void aVerdictTheModelAddsIsNotRead() {
        String clear = answer(false, false, false, false);
        String people = answer(true, false, false, false);

        assertThat(SceneCheck.read(clear.replaceFirst("\\{", "{\"verdict\":\"fail\","), true)).isEqualTo(found());
        assertThat(SceneCheck.read(people.replaceFirst("\\{", "{\"verdict\":\"pass\","), true))
                .isEqualTo(found(EXTRA_PEOPLE));
    }

    @Test
    void aLiveActionFilmIsNotAskedForPhotorealPeopleAndAnAnswerToThatIsNotRead() {
        String without = answer(false, false, false, true).replace("\"photorealPerson\":false,", "");

        assertThat(SceneCheck.asked(true)).containsExactlyElementsOf(ASKED);
        assertThat(SceneCheck.asked(false)).containsExactly(EXTRA_PEOPLE, PANELS_OR_CUT, DRAWN_TEXT);
        assertThat(SceneCheck.read(without, false)).isEqualTo(found(DRAWN_TEXT));
        assertThat(SceneCheck.read(without, true)).as("a drawn film was asked").isEqualTo(UNREADABLE);
        assertThat(SceneCheck.read(answer(false, false, true, false), false)).isEqualTo(found());
    }

    @Test
    void anAnswerThatIsNotCompleteIsNeverRead() {
        String clear = answer(false, false, false, false);
        List<String> unreadable = new ArrayList<>(List.of("", "no finding", "null", "[]", "[" + clear + "]", "{}",
                clear + clear, clear.substring(0, clear.length() - 1),
                clear.replace("[\"A girl\",\"A girl\"]", "[]"),
                clear.replace("[\"A girl\",\"A girl\"]", "\"A girl\""),
                clear.replace("[\"A girl\",\"A girl\"]", "[1]"),
                clear.replace("[\"A girl\",\"A girl\"]", "[\"\"]"),
                clear.replace("[\"A girl\",\"A girl\"]", "[\"A girl\",\" \"]"),
                clear.replace("\"drawnText\":false", "\"drawnText\":true,\"drawnText\":false")));
        for (String field : List.of("seen", "framesReadable", "extraPeople", "panelsOrCut", "photorealPerson",
                "drawnText")) {
            unreadable.add(clear.replace("\"" + field + "\"", "\"other\""));
        }
        for (String value : List.of("null", "\"false\"", "0", "\"no\"")) {
            unreadable.add(clear.replace("\"extraPeople\":false", "\"extraPeople\":" + value));
            unreadable.add(clear.replace("\"framesReadable\":true", "\"framesReadable\":" + value));
        }

        assertThat(unreadable)
                .allSatisfy(answer -> assertThat(SceneCheck.read(answer, true)).isEqualTo(UNREADABLE));
    }

    @Test
    void onlyAStoredListOfFindingsIsClearOrAProblem() {
        FilmTake clip = film.clip(film.first);

        assertThat(film.checking(clip, Films.NOW).state(Films.NOW)).isEqualTo(State.CHECKING);
        assertThat(film.checked(clip, List.of()).state(LATE)).isEqualTo(State.CLEAR);
        assertThat(film.checked(clip, List.of(EXTRA_PEOPLE, DRAWN_TEXT)).state(LATE)).isEqualTo(State.PROBLEM);
        assertThat(film.checked(clip, null).state(Films.NOW)).isEqualTo(State.UNKNOWN);
        assertThat(film.checking(clip, Films.NOW).state(LATE)).as("nobody ended it in time")
                .isEqualTo(State.UNKNOWN);
        assertThat(film.checking(clip, Films.NOW).state(Films.NOW.plus(Duration.ofMinutes(10))))
                .isEqualTo(State.CHECKING);
    }

    private List<UUID> toCheck(Instant now) {
        return SceneCheck.toCheck(film.content(), now).stream().map(FilmTake::id).toList();
    }

    @Test
    void aPressLooksAtTheClipsInUseThatHaveNoResult() {
        FilmTake first = film.clip(film.first);
        FilmTake second = film.clip(film.second);
        assertThat(toCheck(Films.NOW)).containsExactly(first.id(), second.id());

        film.checked(first, List.of(EXTRA_PEOPLE));
        film.checking(second, Films.NOW);
        assertThat(toCheck(Films.NOW)).isEmpty();
        film.checked(second, List.of());
        assertThat(toCheck(LATE)).isEmpty();

        FilmTake newer = film.shotAgain(film.first);
        assertThat(toCheck(LATE)).as("a new clip has no result of its own").containsExactly(newer.id());
        film.choose(first);
        assertThat(toCheck(LATE)).as("the earlier clip kept its result").isEmpty();
    }

    @Test
    void aClipThatCouldNotBeCheckedIsLookedAtAgainTwiceAtMost() {
        FilmTake clip = film.clip(film.first);
        film.checked(film.clip(film.second), List.of());
        UUID run = UUID.randomUUID();

        for (int asks = 1; asks <= 2; asks++) {
            film.checked(new SceneCheck(clip.id(), Films.NOW, asks, run, null, 0, Films.NOW, null));
            assertThat(toCheck(Films.NOW)).as("asked %d times", asks).containsExactly(clip.id());
            film.checked(new SceneCheck(clip.id(), Films.NOW, asks, run, null, 0, null, null));
            assertThat(toCheck(LATE)).as("out of time, asked %d times", asks).containsExactly(clip.id());
        }
        film.checked(new SceneCheck(clip.id(), Films.NOW, 3, run, null, 0, Films.NOW, null));
        assertThat(toCheck(LATE)).isEmpty();
        film.checked(new SceneCheck(clip.id(), Films.NOW, 3, run, null, 0, null, null));
        assertThat(toCheck(LATE)).isEmpty();
    }

    @Test
    void aCardAnUnfinishedFilmAndADeletedOneHaveNothingToCheck() {
        Films withCard = new Films();
        withCard.card(4, "Nửa đêm, nước sông dâng cao.");
        withCard.finished();
        assertThat(SceneCheck.toCheck(withCard.content(), Films.NOW)).extracting(FilmTake::itemId)
                .containsExactly(withCard.first.id(), withCard.second.id());

        Films shooting = new Films().storyboard();
        shooting.shootAgreed = 1000L;
        shooting.done(FilmTake.Kind.CLIP, shooting.first.id());
        assertThat(SceneCheck.toCheck(shooting.content(), Films.NOW)).isEmpty();

        film.deletedAt = Films.NOW;
        assertThat(toCheck(Films.NOW)).isEmpty();
    }

    @Test
    void theOpenChecksComeInTheOrderOfTheScenesAlsoOfAClipNoLongerInUse() {
        FilmTake first = film.clip(film.first);
        FilmTake second = film.clip(film.second);
        film.checking(second, Films.NOW);
        film.checking(first, Films.NOW);
        film.shotAgain(film.first);

        assertThat(SceneCheck.open(film.content())).extracting(SceneCheck::takeId)
                .containsExactly(first.id(), second.id());

        film.checked(first, List.of());
        assertThat(SceneCheck.open(film.content())).extracting(SceneCheck::takeId).containsExactly(second.id());
    }

    @Test
    void aSilentJudgementIsTakenOverOnceAndNoneBeginsTooLateToEndInTime() {
        UUID take = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        Instant asked = Films.NOW;
        SceneCheck fresh = new SceneCheck(take, asked, 1, run, null, 0, null, null);
        SceneCheck once = new SceneCheck(take, asked, 1, run, asked, 1, null, null);
        SceneCheck twice = new SceneCheck(take, asked, 1, run, asked.plusSeconds(200), 2, null, null);

        assertThat(fresh.claimable(asked)).isTrue();
        assertThat(once.claimable(asked.plusSeconds(180))).as("it may still answer").isFalse();
        assertThat(once.claimable(asked.plusSeconds(181))).isTrue();
        assertThat(once.lost(asked.plusSeconds(181))).isFalse();
        assertThat(twice.claimable(asked.plusSeconds(400))).isFalse();
        assertThat(twice.lost(asked.plusSeconds(380))).isFalse();
        assertThat(twice.lost(asked.plusSeconds(381))).isTrue();
        assertThat(fresh.claimable(asked.plus(Duration.ofMinutes(7)))).isTrue();
        assertThat(fresh.claimable(asked.plus(Duration.ofMinutes(7)).plusSeconds(1))).isFalse();
    }
}
