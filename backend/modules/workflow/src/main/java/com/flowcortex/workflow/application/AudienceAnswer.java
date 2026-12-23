package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.workflow.application.VirtualAudience.Reaction;
import com.flowcortex.workflow.application.VirtualAudience.Viewer;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Which of the AI's answers about the viewers may be shown. Who leaves where is all or nothing, because a missing
 * or invented viewer would be a lie; a reason that could mislead or offend is only hidden.
 */
final class AudienceAnswer {

    private static final int MAX_REASON = 120;
    /** Number words such as "một" and "hai" are allowed: hiding every reason with them would leave few. */
    private static final Pattern AMOUNT = Pattern.compile("[\\p{N}\\p{Sc}%％]|" + DubRuleCheck.WORD_START
            + "(?:nghìn|ngàn|triệu|(?:tỷ|tỉ)(?!\\s+(?:mỉ|lệ))|trăm|mươi|chục|rưỡi|nửa giá|miễn phí"
            + "|(?:một|hai|ba|bốn|năm|sáu|bảy|tám|chín|mười|mấy|vài)\\s+đồng)" + DubRuleCheck.WORD_END,
            DubRuleCheck.IGNORE_CASE);
    /** Known endings only: a full stop without a space after it is an ordinary slip. */
    private static final Pattern LINK = Pattern.compile("://|www\\.|[\\p{L}\\p{N}-]\\."
            + "(?:com|net|org|vn|shop|store|app|io|ly|link)" + DubRuleCheck.WORD_END, DubRuleCheck.IGNORE_CASE);
    /** Chinese or any other script, and invisible characters, which could split a refused word. */
    private static final Pattern UNREADABLE = Pattern.compile("[\\p{IsHan}\\p{Cf}]|[\\p{L}&&[^\\p{IsLatin}]]");
    private static final Pattern SWEARING = Pattern.compile(DubRuleCheck.WORD_START
            + "(?:địt|đụ|đéo|lồn|cặc|buồi|đĩ|cứt|đm|đcm|vcl|vkl|vl|ngu|mẹ kiếp|khốn nạn|chó má|như hạch|fuck|shit)"
            + DubRuleCheck.WORD_END, DubRuleCheck.IGNORE_CASE);
    /** The marks of a decomposed Vietnamese text, and đ, which does not decompose. */
    private static final Pattern DIACRITIC = Pattern.compile(
            "[\\u0300\\u0301\\u0302\\u0303\\u0306\\u0309\\u031B\\u0323đĐ]");

    private AudienceAnswer() {
    }

    /**
     * The five viewers in their fixed order, or {@code null} when the answer is unusable.
     *
     * @param readable the indexes of the lines the AI was given
     */
    static List<Reaction> read(ObjectMapper json, String answer, Set<Integer> readable) {
        JsonNode list;
        try {
            list = answer == null ? null : json.readTree(answer);
        } catch (JsonProcessingException e) {
            return null;
        }
        if (list == null || !list.isArray()) {
            return null;
        }
        Map<Viewer, Reaction> reactions = new EnumMap<>(Viewer.class);
        for (JsonNode entry : list) {
            Reaction reaction = reaction(entry, readable);
            if (reaction == null || reactions.putIfAbsent(reaction.viewer(), reaction) != null) {
                return null;
            }
        }
        boolean usable = reactions.size() == Viewer.values().length
                && reactions.values().stream().map(Reaction::reason).anyMatch(Objects::nonNull);
        return usable ? List.copyOf(reactions.values()) : null;
    }

    private static Reaction reaction(JsonNode entry, Set<Integer> readable) {
        Viewer viewer = Arrays.stream(Viewer.values())
                .filter(known -> known.key().equals(entry.path("viewer").textValue())).findFirst().orElse(null);
        if (viewer == null || !entry.path("stays").isBoolean()) {
            return null;
        }
        Integer leavesAt = null;
        if (!entry.path("stays").booleanValue()) {
            JsonNode index = entry.path("index");
            if (!index.isIntegralNumber() || !index.canConvertToInt() || !readable.contains(index.intValue())) {
                return null;
            }
            leavesAt = index.intValue();
        }
        return new Reaction(viewer, leavesAt, reason(entry.path("reason").textValue()));
    }

    /** The reason as it may be shown, or {@code null} when it has to stay hidden. */
    private static String reason(String written) {
        if (written == null) {
            return null;
        }
        String reason = DubRuleCheck.plain(written);
        boolean shown = reason.codePointCount(0, reason.length()) <= MAX_REASON
                && DIACRITIC.matcher(Normalizer.normalize(reason, Normalizer.Form.NFD)).find()
                && !AMOUNT.matcher(reason).find()
                && !LINK.matcher(reason).find()
                && !UNREADABLE.matcher(reason).find()
                && !SWEARING.matcher(reason).find();
        return shown ? reason : null;
    }
}
