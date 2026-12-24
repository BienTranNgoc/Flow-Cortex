package com.flowcortex.film.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.film.domain.LineTrack.Fit;
import com.flowcortex.film.domain.LineTrack.Placed;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LineTrackTest {

    private final Films film = new Films();

    private static Film.Line line(Film.Scene scene, int position) {
        return new Film.Line(UUID.randomUUID(), scene.id(), position, null, "w", "");
    }

    @Test
    void linesThatFitPlayAtNormalSpeedFromAQuarterSecondIn() {
        Film.Line one = line(film.first, 1);
        Film.Line two = line(film.first, 2);
        Film.Line next = line(film.second, 3);

        assertThat(LineTrack.place(List.of(film.first, film.second), List.of(one, two, next),
                Map.of(one.id(), 1000, two.id(), 1200, next.id(), 500)))
                .containsExactly(new Placed(one.id(), 0.25, 1), new Placed(two.id(), 1.45, 1),
                        new Placed(next.id(), 5.25, 1));
    }

    @Test
    void aLineTooLongIsSpedUpAndTheNextOneWaitsForIt() {
        Film.Line one = line(film.first, 1);
        Film.Line next = line(film.second, 2);

        List<Placed> placed = LineTrack.place(List.of(film.first, film.second), List.of(one, next),
                Map.of(one.id(), 6000, next.id(), 1000));

        assertThat(placed.get(0).speedUp()).isEqualTo(1.2);
        assertThat(placed.get(1).start()).as("5.25 s is the place, the first line ends at 0.25 + 5").isEqualTo(5.25);
        assertThat(LineTrack.place(List.of(film.first, film.second), List.of(one, next),
                Map.of(one.id(), 7200, next.id(), 1000)).get(1).start()).isEqualTo(6.25);
    }

    @Test
    void onlyAsFastAsNeeded() {
        Film.Line one = line(film.first, 1);

        // 4.785 s in 5 - 0.4 - 0.25 = 4.35 s of room
        assertThat(LineTrack.place(List.of(film.first), List.of(one), Map.of(one.id(), 4785)).getFirst().speedUp())
                .isEqualTo(1.1);
    }

    @Test
    void aLineWithoutSoundLeavesTheOthersTheirPlace() {
        Film.Line silent = line(film.first, 1);
        Film.Line heard = line(film.first, 2);

        assertThat(LineTrack.place(List.of(film.first), List.of(silent, heard), Map.of(heard.id(), 1000)))
                .containsExactly(new Placed(heard.id(), 0.25, 1));
    }

    @Test
    void theSceneSaysWhetherReadingFasterIsEnough() {
        assertThat(LineTrack.fit(5, List.of(4600))).isEqualTo(Fit.FITS);
        assertThat(LineTrack.fit(5, List.of(5000))).isEqualTo(Fit.FASTER);
        assertThat(LineTrack.fit(5, List.of(6000))).isEqualTo(Fit.CUT_WORDS);
    }
}
