package com.flowcortex.film.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The captions of a film, worked out from the words of its lines and from where each line is heard, without listening
 * to it: every syllable of a line has an equal share of the line's time, and in Vietnamese a written word is one.
 * The page splits the captions of a storyboard by the same rule in {@code filmCaptions.ts}: change both together.
 */
public final class Captions {

    /** A word on screen from {@code start} to {@code end}, in seconds; {@code lineBreak} ends its caption. */
    public record Word(String word, double start, double end, boolean lineBreak) {
    }

    private Captions() {
    }

    /**
     * The words of every placed line in film order. No caption holds words of two lines, runs into the next line or
     * passes the end of the film.
     *
     * @param placed  in film order
     * @param words   what each line was read with, by line id
     * @param soundMs the length of each line's sound by line id
     * @param most    the most words a caption holds
     */
    public static List<Word> of(List<LineTrack.Placed> placed, Map<UUID, String> words, Map<UUID, Integer> soundMs,
            int filmSeconds, int most) {
        List<Word> captions = new ArrayList<>();
        for (int i = 0; i < placed.size(); i++) {
            LineTrack.Placed line = placed.get(i);
            double end = Math.min(filmSeconds, line.start() + soundMs.get(line.lineId()) / 1000.0 / line.speedUp());
            if (i + 1 < placed.size()) {
                end = Math.min(end, placed.get(i + 1).start());
            }
            if (end > line.start()) {
                add(captions, spoken(words.get(line.lineId())), line.start(), end, most);
            }
        }
        return captions;
    }

    /** As few captions as hold the words, of nearly equal length, so that no word is left over on its own. */
    private static void add(List<Word> captions, List<String> words, double start, double end, int most) {
        int count = words.size();
        if (count == 0) {
            return;
        }
        double each = (end - start) / count;
        int groups = Math.ceilDiv(count, most);
        int group = 0;
        int inGroup = 0;
        for (int i = 0; i < count; i++) {
            inGroup++;
            boolean last = inGroup == count / groups + (group < count % groups ? 1 : 0);
            captions.add(new Word(words.get(i), thousandths(start + each * i), thousandths(start + each * (i + 1)),
                    last));
            if (last) {
                group++;
                inGroup = 0;
            }
        }
    }

    /** The written words of a line; a sign without a letter or digit stays with the word before it. */
    private static List<String> spoken(String line) {
        List<String> words = new ArrayList<>();
        String signs = "";
        for (String token : line.strip().split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            if (token.codePoints().anyMatch(Character::isLetterOrDigit)) {
                words.add(signs + token);
                signs = "";
            } else if (words.isEmpty()) {
                signs += token + " ";
            } else {
                words.set(words.size() - 1, words.getLast() + " " + token);
            }
        }
        // A line of signs only is still shown: a film with no word to show would have no caption step.
        if (words.isEmpty() && !signs.isEmpty()) {
            words.add(signs.strip());
        }
        return words;
    }

    private static double thousandths(double value) {
        return Math.round(value * 1000) / 1000.0;
    }
}
