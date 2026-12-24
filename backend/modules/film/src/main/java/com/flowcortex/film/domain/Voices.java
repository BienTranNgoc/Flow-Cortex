package com.flowcortex.film.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Gives each speaking role one voice. */
public final class Voices {

    private Voices() {
    }

    /**
     * The voice of every speaker, by its script id. Speakers get different voices while the list lasts; then those
     * that never speak in the same scene share first. The writer's proposal is kept where the rules allow it.
     * {@code voices} must not be empty.
     */
    public static Map<String, String> assign(Script script, List<Voice> voices) {
        Map<String, Set<String>> heardWith = heardWith(script);
        List<String> ids = voices.stream().map(Voice::id).toList();
        Map<String, String> proposals = proposals(script, heardWith.keySet(), ids);
        // The speakers with the most partners choose first, so that sharing stays possible for the others.
        List<String> order = new ArrayList<>(heardWith.keySet());
        order.sort(Comparator.comparingInt((String who) -> heardWith.get(who).size()).reversed());
        Map<String, String> given = new LinkedHashMap<>();
        for (String who : order) {
            List<String> free = ids.stream().filter(id -> !given.containsValue(id)).toList();
            List<String> pool = free.isEmpty() ? leastHeard(ids, given, heardWith.get(who)) : free;
            String proposed = proposals.get(who);
            String chosen = proposed != null && pool.contains(proposed) ? proposed
                    : pool.stream().filter(id -> !proposals.containsValue(id)).findFirst().orElse(pool.getFirst());
            given.put(who, chosen);
        }
        return given;
    }

    private static Map<String, Set<String>> heardWith(Script script) {
        Map<String, Set<String>> heardWith = new LinkedHashMap<>();
        for (Script.Scene scene : script.scenes()) {
            List<String> speakers = scene.lines().stream().map(Script.Line::speaker).distinct().toList();
            for (String who : speakers) {
                heardWith.computeIfAbsent(who, key -> new LinkedHashSet<>())
                        .addAll(speakers.stream().filter(other -> !other.equals(who)).toList());
            }
        }
        return heardWith;
    }

    private static Map<String, String> proposals(Script script, Set<String> speakers, List<String> ids) {
        Map<String, String> proposals = new LinkedHashMap<>();
        for (Script.Role role : script.characters()) {
            if (speakers.contains(role.key()) && role.voice() != null && ids.contains(role.voice())) {
                proposals.put(role.key(), role.voice());
            }
        }
        if (speakers.contains(ScriptRules.NARRATOR) && script.narratorVoice() != null
                && ids.contains(script.narratorVoice())) {
            proposals.put(ScriptRules.NARRATOR, script.narratorVoice());
        }
        return proposals;
    }

    /** The voices held by the fewest of a speaker's partners, then those held by the fewest roles. */
    private static List<String> leastHeard(List<String> ids, Map<String, String> given, Set<String> partners) {
        Comparator<String> order = Comparator
                .<String>comparingLong(id -> given.entrySet().stream()
                        .filter(entry -> entry.getValue().equals(id) && partners.contains(entry.getKey())).count())
                .thenComparingLong(id -> given.values().stream().filter(id::equals).count());
        String best = ids.stream().min(order).orElseThrow();
        return ids.stream().filter(id -> order.compare(id, best) == 0).toList();
    }
}
