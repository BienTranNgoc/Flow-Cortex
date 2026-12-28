package com.flowcortex.film.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** An accepted script as the items of a film. {@code scriptJson} is the script itself, kept beside them. */
public record Layout(String title, String narratorVoice, List<String> leftOut, String scriptJson,
        List<Film.Cast> characters, List<Film.Place> places, List<Film.Scene> scenes, List<Film.Line> lines) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** {@code voices} holds the voice of each speaker by its script id, as {@link Voices#assign} gives it. */
    public static Layout of(Script script, Map<String, String> voices) {
        return of(script, voices, List.of());
    }

    /** As {@link #of(Script, Map)}, with the member's pictures that the script chose from. */
    public static Layout of(Script script, Map<String, String> voices, List<Film.Reference> references) {
        Map<Integer, UUID> pictures = new HashMap<>();
        references.forEach(reference -> pictures.put(reference.number(), reference.id()));
        List<Film.Cast> characters = new ArrayList<>();
        Map<String, UUID> characterIds = new LinkedHashMap<>();
        for (Script.Role role : script.characters()) {
            Film.Cast character = new Film.Cast(UUID.randomUUID(), characters.size() + 1, role.key(), role.name(),
                    role.look(), voices.get(role.key()), pictures.get(role.reference()));
            characters.add(character);
            characterIds.put(role.key(), character.id());
        }
        List<Film.Place> places = new ArrayList<>();
        Map<String, UUID> placeIds = new LinkedHashMap<>();
        for (Script.Role role : script.places()) {
            Film.Place place = new Film.Place(UUID.randomUUID(), places.size() + 1, role.key(), role.name(),
                    role.look(), pictures.get(role.reference()));
            places.add(place);
            placeIds.put(role.key(), place.id());
        }
        List<Film.Scene> scenes = new ArrayList<>();
        List<Film.Line> lines = new ArrayList<>();
        for (Script.Scene written : script.scenes()) {
            Film.Scene scene = new Film.Scene(UUID.randomUUID(), scenes.size() + 1, placeIds.get(written.place()),
                    written.seconds(), written.time(), written.summary(), written.picture(), written.motion(),
                    written.cast().stream().map(characterIds::get).toList(), written.cardText());
            scenes.add(scene);
            for (Script.Line line : written.lines()) {
                lines.add(new Film.Line(UUID.randomUUID(), scene.id(), lines.size() + 1,
                        characterIds.get(line.speaker()), line.text(), line.manner()));
            }
        }
        return new Layout(script.title(), voices.get(ScriptRules.NARRATOR), script.leftOut(),
                JSON.writeValueAsString(script), List.copyOf(characters), List.copyOf(places), List.copyOf(scenes),
                List.copyOf(lines));
    }
}
