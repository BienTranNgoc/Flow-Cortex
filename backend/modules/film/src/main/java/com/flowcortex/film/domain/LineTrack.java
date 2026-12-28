package com.flowcortex.film.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Where each line is heard: in its scene, after the line before it, and faster only as far as needed. */
public final class LineTrack {

    static final double LEAD_SECONDS = 0.25;
    static final double GAP_SECONDS = 0.2;
    static final double TAIL_SECONDS = 0.4;
    static final double OVERRUN_ALLOWED_SECONDS = 0.3;
    static final double MAX_SPEED_UP = 1.2;

    /** {@code start} is in seconds from the start of the film. */
    public record Placed(UUID lineId, double start, double speedUp) {
    }

    /** Whether the lines of a scene fit it as they are, when read faster, or only with fewer words. */
    public enum Fit {
        FITS, FASTER, CUT_WORDS
    }

    private LineTrack() {
    }

    /**
     * The place of every line that has a sound, in film order.
     *
     * @param scenes  in film order
     * @param soundMs the length of each made sound by line id
     */
    public static List<Placed> place(List<Film.Scene> scenes, List<Film.Line> lines, Map<UUID, Integer> soundMs) {
        List<Placed> placed = new ArrayList<>();
        double sceneStart = 0;
        double previousEnd = 0;
        for (Film.Scene scene : scenes) {
            double sceneEnd = sceneStart + scene.seconds();
            List<Film.Line> heard = lines.stream()
                    .filter(line -> line.sceneId().equals(scene.id()) && soundMs.containsKey(line.id()))
                    .sorted(Comparator.comparingInt(Film.Line::position))
                    .toList();
            if (!heard.isEmpty()) {
                double start = Math.max(sceneStart + LEAD_SECONDS, previousEnd);
                double room = sceneEnd - TAIL_SECONDS - start - GAP_SECONDS * (heard.size() - 1);
                double speedUp = speedUp(seconds(heard.stream().map(line -> soundMs.get(line.id())).toList()), room);
                for (Film.Line line : heard) {
                    placed.add(new Placed(line.id(), thousandths(start), speedUp));
                    previousEnd = start + soundMs.get(line.id()) / 1000.0 / speedUp;
                    start = previousEnd + GAP_SECONDS;
                }
            }
            sceneStart = sceneEnd;
        }
        return placed;
    }

    public static Fit fit(int sceneSeconds, List<Integer> soundMs) {
        if (soundMs.isEmpty()) {
            return Fit.FITS;
        }
        double margins = LEAD_SECONDS + GAP_SECONDS * (soundMs.size() - 1) + TAIL_SECONDS - sceneSeconds;
        double spoken = seconds(soundMs);
        if (spoken + margins <= OVERRUN_ALLOWED_SECONDS) {
            return Fit.FITS;
        }
        return spoken / MAX_SPEED_UP + margins <= OVERRUN_ALLOWED_SECONDS ? Fit.FASTER : Fit.CUT_WORDS;
    }

    private static double speedUp(double spoken, double room) {
        if (spoken <= room) {
            return 1;
        }
        if (room <= 0) {
            return MAX_SPEED_UP;
        }
        // Rounded up so the lines end in time; the small margin keeps float noise from adding a step.
        return Math.min(MAX_SPEED_UP, Math.ceil(spoken / room * 1000 - 1e-6) / 1000);
    }

    private static double seconds(List<Integer> milliseconds) {
        return milliseconds.stream().mapToInt(Integer::intValue).sum() / 1000.0;
    }

    private static double thousandths(double value) {
        return Math.round(value * 1000) / 1000.0;
    }
}
