package com.flowcortex.asset.domain;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Pure reading of the PATCH and bulk bodies of the asset library. Values are only normalised here (NFC, whitespace
 * collapsed, trimmed, bounded in code points); folding tag labels to keys, dropping labels that fold alike and the
 * per-asset tag limit are decided by the database's {@code asset_search_fold}, never re-implemented in Java.
 * A violation throws {@link AssetRequestRejected} naming the body field.
 */
public final class AssetEdits {

    public static final int MAX_TITLE_CODE_POINTS = 200;
    public static final int MAX_LABEL_CODE_POINTS = 40;
    public static final int MAX_BULK_IDS = 200;

    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+");
    // UUID.fromString accepts short groups such as "1-1-1-1-1"; the API takes only the canonical 8-4-4-4-12 form.
    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private AssetEdits() {}

    /** Bulk operation named by {@code action}; the wire value is the lower-case name. */
    public enum Action {
        TAG,
        UNTAG,
        FAVORITE,
        UNFAVORITE,
        TRASH;

        static Optional<Action> of(String wire) {
            for (Action action : values()) {
                if (action.name().toLowerCase(Locale.ROOT).equals(wire)) {
                    return Optional.of(action);
                }
            }
            return Optional.empty();
        }
    }

    /** Fields a PATCH sent; an absent field stays absent so the writer leaves the column alone. */
    public record Patch(Optional<String> title, Optional<Boolean> favorite, Optional<List<String>> tags) {}

    /** A bulk request: distinct ids in request order; {@code tag} is set only for {@code tag} and {@code untag}. */
    public record Bulk(List<UUID> ids, Action action, String tag, boolean force) {}

    public static Patch parsePatch(JsonNode body) {
        requireObject(body);
        Optional<String> title = Optional.empty();
        Optional<Boolean> favorite = Optional.empty();
        Optional<List<String>> tags = Optional.empty();
        if (body.has("title")) {
            JsonNode node = body.get("title");
            if (!node.isString()) {
                throw new AssetRequestRejected("title");
            }
            title = Optional.of(title(node.stringValue()));
        }
        if (body.has("favorite")) {
            JsonNode node = body.get("favorite");
            if (!node.isBoolean()) {
                throw new AssetRequestRejected("favorite");
            }
            favorite = Optional.of(node.booleanValue());
        }
        if (body.has("tags")) {
            tags = Optional.of(labels(body.get("tags")));
        }
        return new Patch(title, favorite, tags);
    }

    public static Bulk parseBulk(JsonNode body) {
        requireObject(body);
        List<UUID> ids = ids(body.get("ids"));
        Action action = action(body.get("action"));
        String tag = null;
        if (action == Action.TAG || action == Action.UNTAG) {
            JsonNode node = body.get("tag");
            if (node == null || !node.isString()) {
                throw new AssetRequestRejected("tag");
            }
            tag = label(node.stringValue(), "tag");
        }
        boolean force = false;
        if (body.has("force")) {
            JsonNode node = body.get("force");
            if (!node.isBoolean()) {
                throw new AssetRequestRejected("force");
            }
            force = node.booleanValue();
        }
        return new Bulk(ids, action, tag, force);
    }

    /** Normalised title, 1-200 code points; blank or longer is rejected naming {@code title}. */
    public static String title(String value) {
        String title = normalize(value);
        if (title.isEmpty() || title.codePointCount(0, title.length()) > MAX_TITLE_CODE_POINTS) {
            throw new AssetRequestRejected("title");
        }
        return title;
    }

    /** Normalised tag label, 1-40 code points; blank or longer is rejected naming {@code parameter}. */
    public static String label(String value, String parameter) {
        String label = normalize(value);
        if (label.isEmpty() || label.codePointCount(0, label.length()) > MAX_LABEL_CODE_POINTS) {
            throw new AssetRequestRejected(parameter);
        }
        return label;
    }

    private static void requireObject(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new AssetRequestRejected("body");
        }
    }

    private static List<String> labels(JsonNode node) {
        if (!node.isArray()) {
            throw new AssetRequestRejected("tags");
        }
        List<String> labels = new ArrayList<>(node.size());
        for (JsonNode element : node) {
            if (!element.isString()) {
                throw new AssetRequestRejected("tags");
            }
            labels.add(label(element.stringValue(), "tags"));
        }
        return List.copyOf(labels);
    }

    private static List<UUID> ids(JsonNode node) {
        if (node == null || !node.isArray() || node.isEmpty() || node.size() > MAX_BULK_IDS) {
            throw new AssetRequestRejected("ids");
        }
        Set<UUID> distinct = new LinkedHashSet<>();
        for (JsonNode element : node) {
            if (!element.isString() || !UUID_TEXT.matcher(element.stringValue()).matches()) {
                throw new AssetRequestRejected("ids");
            }
            distinct.add(UUID.fromString(element.stringValue()));
        }
        return List.copyOf(distinct);
    }

    private static Action action(JsonNode node) {
        if (node == null || !node.isString()) {
            throw new AssetRequestRejected("action");
        }
        return Action.of(node.stringValue()).orElseThrow(() -> new AssetRequestRejected("action"));
    }

    private static String normalize(String value) {
        return WHITESPACE.matcher(Normalizer.normalize(value, Normalizer.Form.NFC)).replaceAll(" ").strip();
    }
}
