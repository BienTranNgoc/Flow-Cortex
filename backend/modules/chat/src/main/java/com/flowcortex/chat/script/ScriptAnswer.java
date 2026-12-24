package com.flowcortex.chat.script;

import com.flowcortex.chat.cards.ScriptCard;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the writer model's answer and holds it to the limits of a composed video. Pure. {@code script} is set only
 * when there is no problem and the topic is known.
 */
record ScriptAnswer(boolean topicMissing, List<String> problems, VideoScript script) {

    static final int MAX_NARRATION_CHARS = 300;
    static final String NEEDS_CHECK = "needs check";
    private static final int MAX_ASSUMPTIONS = 12;
    private static final int MAX_ASSUMPTION_CHARS = 300;
    private static final List<String> UNSUPPORTED = List.of("MUSIC", "CAPTIONS", "AI_CLIPS", "LANDSCAPE");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)*");
    private static final Pattern THOUSANDS = Pattern.compile("[.,](?=\\d{3}(?!\\d))");

    static ScriptAnswer read(String answer, int photos, List<String> memberTexts) {
        JsonNode root;
        try {
            root = JSON.readTree(answer);
        } catch (JacksonException e) {
            return broken("the answer was not JSON");
        }
        if (root == null || !root.isObject()) {
            return broken("the answer was not a JSON object");
        }
        if (flag(root, "topicMissing")) {
            return new ScriptAnswer(true, List.of(), null);
        }
        List<String> problems = new ArrayList<>();
        String title = text(root, "title");
        if (title.isEmpty() || title.length() > ScriptCard.MAX_TITLE_CHARS || hasControl(title, false)) {
            problems.add("title must be 1 to " + ScriptCard.MAX_TITLE_CHARS + " characters on one line");
        }
        String audio = text(root, "audio");
        if (!List.of(ScriptCard.VOICE_FEMALE, ScriptCard.VOICE_MALE, ScriptCard.SILENT).contains(audio)) {
            problems.add("audio must be VOICE_FEMALE, VOICE_MALE or NONE");
        }
        JsonNode list = root.path("scenes");
        List<VideoScript.Scene> scenes = new ArrayList<>();
        if (!list.isArray() || list.isEmpty() || list.size() > ScriptCard.MAX_SCENES) {
            problems.add("there must be 1 to " + ScriptCard.MAX_SCENES + " scenes");
        } else {
            boolean voiced = !ScriptCard.SILENT.equals(audio);
            for (JsonNode node : list) {
                scenes.add(scene(node, scenes.size() + 1, photos, voiced, problems));
            }
        }
        if (!problems.isEmpty()) {
            return new ScriptAnswer(false, List.copyOf(problems), null);
        }
        List<VideoScript.Assumption> assumptions = assumptions(root.path("assumptions"), scenes);
        if (!"general".equals(text(root, "kind"))) {
            addUnsaidNumbers(assumptions, scenes, memberTexts);
        }
        Set<String> asked = new HashSet<>();
        root.path("unsupported").forEach(item -> asked.add(item.asString("")));
        return new ScriptAnswer(false, List.of(), new VideoScript(title, audio, flag(root, "audioStated"),
                number(root, "requestedScenes"), UNSUPPORTED.stream().filter(asked::contains).toList(),
                List.copyOf(scenes), List.copyOf(assumptions)));
    }

    private static VideoScript.Scene scene(JsonNode node, int number, int photos, boolean voiced,
            List<String> problems) {
        String narration = text(node, "narration");
        String picture = text(node, "picture");
        int photo = number(node, "photo");
        String where = "scene " + number + ": ";
        if (narration.length() > MAX_NARRATION_CHARS) {
            problems.add(where + "narration is longer than " + MAX_NARRATION_CHARS + " characters");
        }
        if (voiced && narration.isEmpty()) {
            problems.add(where + "narration is empty but a voice reads the video");
        }
        if (picture.length() > ScriptCard.MAX_TEXT_CHARS) {
            problems.add(where + "picture is longer than " + ScriptCard.MAX_TEXT_CHARS + " characters");
        }
        if (hasControl(narration, true) || hasControl(picture, true)) {
            problems.add(where + "the text holds control characters");
        }
        if (photo < 0 || photo > photos) {
            problems.add(where + "photo must be 0 to " + photos);
        } else if (photo == 0 && picture.isEmpty()) {
            problems.add(where + "it needs a photo number or a picture description");
        }
        return new VideoScript.Scene(narration, photo, picture);
    }

    /** The model's own list, without entries whose quoted words the scene does not say. */
    private static List<VideoScript.Assumption> assumptions(JsonNode list, List<VideoScript.Scene> scenes) {
        List<VideoScript.Assumption> kept = new ArrayList<>();
        for (JsonNode node : list) {
            int scene = number(node, "scene") - 1;
            String quote = text(node, "quote");
            if (kept.size() >= MAX_ASSUMPTIONS || scene < 0 || scene >= scenes.size() || quote.isEmpty()
                    || !scenes.get(scene).narration().contains(quote)) {
                continue;
            }
            String said = text(node, "text").replaceAll("\\p{Cc}+", " ");
            said = said.isBlank() ? quote : said;
            kept.add(new VideoScript.Assumption(scene,
                    said.substring(0, Math.min(said.length(), MAX_ASSUMPTION_CHARS)), quote));
        }
        return kept;
    }

    private static void addUnsaidNumbers(List<VideoScript.Assumption> assumptions, List<VideoScript.Scene> scenes,
            List<String> memberTexts) {
        Set<String> said = new HashSet<>();
        memberTexts.forEach(message -> NUMBER.matcher(message).results()
                .forEach(match -> said.add(plain(match.group()))));
        for (int i = 0; i < scenes.size(); i++) {
            Matcher matcher = NUMBER.matcher(scenes.get(i).narration());
            while (matcher.find()) {
                String number = matcher.group();
                VideoScript.Assumption entry = new VideoScript.Assumption(i, NEEDS_CHECK, number);
                if (!said.contains(plain(number)) && !assumptions.contains(entry)) {
                    assumptions.add(entry);
                }
            }
        }
    }

    /** 18.000, 18,000 and 18000 are one number. */
    private static String plain(String number) {
        return THOUSANDS.matcher(number).replaceAll("").replace(',', '.');
    }

    private static ScriptAnswer broken(String problem) {
        return new ScriptAnswer(false, List.of(problem), null);
    }

    private static boolean hasControl(String text, boolean lineBreaksAllowed) {
        return text.chars().anyMatch(c -> Character.isISOControl(c) && !(lineBreaksAllowed && c == '\n'));
    }

    /** The field stripped, with one kind of line break; empty when it is not text. */
    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString().replace("\r\n", "\n").replace('\r', '\n').strip() : "";
    }

    private static boolean flag(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isBoolean() && value.booleanValue();
    }

    private static int number(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : 0;
    }
}
