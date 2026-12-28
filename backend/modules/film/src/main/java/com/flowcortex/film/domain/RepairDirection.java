package com.flowcortex.film.domain;

import com.flowcortex.film.domain.SceneCheck.Finding;
import java.util.List;

/**
 * The direction a clip with findings can be shot again with. Every sentence is fixed and says what should be seen,
 * never what was wrong: a clip model draws what it is told of. The model that found it writes none of it.
 */
public final class RepairDirection {

    private RepairDirection() {
    }

    /**
     * One sentence for each finding, after the direction the clip was shot with when both fit; {@code null} when no
     * finding needs one. It is what {@link ScriptCheck#typed} leaves of it, so the text shown is the text sent.
     */
    public static String of(Film.Content content, FilmTake clip, List<Finding> findings) {
        LineCheck.Language language = LineHearing.language(content);
        List<String> names = names(content, clip);
        List<String> sentences = sentences(language, findings, named(language, names));
        if (sentences.isEmpty()) {
            return null;
        }
        if (names.stream().anyMatch(String::isEmpty) || length(String.join(" ", sentences)) > ScriptRules.MAX_NOTE) {
            sentences = sentences(language, findings, counted(language, names.size()));
        }
        String direction = String.join(" ", sentences);
        String note = clip.madeWith() == null ? null : clip.madeWith().note();
        if (note != null) {
            List<String> added = sentences.stream().filter(sentence -> !note.contains(sentence)).toList();
            String both = added.isEmpty() ? note : closed(note) + " " + String.join(" ", added);
            if (length(both) <= ScriptRules.MAX_NOTE) {
                direction = both;
            }
        }
        return ScriptCheck.typed(direction, ScriptRules.MAX_NOTE);
    }

    /** Who is in the scene of the clip, as a typed note may name them. */
    private static List<String> names(Film.Content content, FilmTake clip) {
        return content.scenes().stream()
                .filter(scene -> scene.id().equals(clip.itemId()))
                .flatMap(scene -> scene.characterIds().stream().distinct())
                .flatMap(id -> content.characters().stream().filter(character -> character.id().equals(id)))
                .map(character -> ScriptCheck.typed(character.name(), ScriptRules.MAX_NAME))
                .toList();
    }

    /** The sentences in the order of the findings; {@code people} is the one about who is in the scene. */
    private static List<String> sentences(LineCheck.Language language, List<Finding> findings, String people) {
        boolean vietnamese = language == LineCheck.Language.VI;
        return findings.stream().distinct().sorted().filter(finding -> finding != Finding.NO_PICTURE)
                .map(finding -> switch (finding) {
                    case EXTRA_PEOPLE -> people;
                    case PANELS_OR_CUT -> vietnamese ? "Một cú máy liền mạch, một khung hình đầy, cùng một nơi."
                            : "One continuous shot, one full frame, the same place throughout.";
                    case PHOTOREAL_PERSON -> vietnamese ? "Mọi nhân vật giữ nét vẽ của hình mở đầu."
                            : "Every character keeps the drawn look of the opening picture.";
                    case DRAWN_TEXT -> vietnamese ? "Các bề mặt trong cảnh để trơn."
                            : "All surfaces in the scene stay plain.";
                    case NO_PICTURE -> throw new IllegalStateException("No sentence for " + finding);
                })
                .toList();
    }

    private static String named(LineCheck.Language language, List<String> names) {
        if (names.isEmpty()) {
            return counted(language, 0);
        }
        boolean vietnamese = language == LineCheck.Language.VI;
        String last = names.getLast();
        String all = names.size() == 1 ? last : String.join(", ", names.subList(0, names.size() - 1))
                + (vietnamese ? " và " : " and ") + last;
        return vietnamese ? "Trong cảnh chỉ có " + all + ", đúng như hình mở đầu, từ đầu đến cuối."
                : "Only " + all + " in the scene, as in the opening picture, from beginning to end.";
    }

    /** For names that do not fit or cannot be written, and for a scene that shows nobody. */
    private static String counted(LineCheck.Language language, int people) {
        if (language == LineCheck.Language.VI) {
            return "Trong cảnh chỉ có " + (people == 0 ? "nơi chốn" : people + " nhân vật")
                    + " của hình mở đầu, từ đầu đến cuối.";
        }
        return "Only the " + switch (people) {
            case 0 -> "place";
            case 1 -> "one character";
            default -> people + " characters";
        } + " of the opening picture in the scene, from beginning to end.";
    }

    private static String closed(String note) {
        return ".!?…".indexOf(note.charAt(note.length() - 1)) >= 0 ? note : note + ".";
    }

    private static int length(String text) {
        return text.codePointCount(0, text.length());
    }
}
