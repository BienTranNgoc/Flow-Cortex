package com.flowcortex.workflow.api;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One run a server module asks for: its steps as the engine runs them, the run's input and the files it starts from.
 *
 * <p>A step's {@code config} is the JSON the step type reads. To read sources it names them under {@code runInput}:
 * one name, or a list whose entries are a name or {@code {"source": name, "as": inputKey}}, handed to the step in
 * the listed order. A single name is handed over under the input key {@code image}, a listed one under its
 * {@code as}, or else its own name.
 *
 * @param title      the run's own name
 * @param input      the run's input, or {@code null}
 * @param sources    the files the run is given, each copied into the run before it starts
 * @param keepResult true for the run whose video goes to the owner's library, titled after {@code input}; the
 *                   files of every other system run stay out of it
 */
public record SystemRunRequest(String title, List<Step> steps, String input, List<Source> sources,
        boolean keepResult) {

    /** A run on the way, which leaves nothing in the library. */
    public SystemRunRequest(String title, List<Step> steps, String input, List<Source> sources) {
        this(title, steps, input, sources, false);
    }

    public record Step(String name, String type, String config) {
    }

    /** A file of the owner's, or a sound of the product, that the run starts from, under a name its steps use. */
    public record Source(String name, UUID runId, int stepOrder, String outputName, UUID uploadId, String stockKey,
            UUID filmPictureId) {

        private static final Pattern NAME = Pattern.compile("[a-z0-9_-]{1,32}");

        public Source {
            if (name == null || !NAME.matcher(name).matches()) {
                throw new IllegalArgumentException("A source name is 1 to 32 of a-z, 0-9, _ and -: " + name);
            }
        }

        /** The file {@code outputName} that step {@code stepOrder} of an earlier run stored. */
        public static Source output(String name, UUID runId, int stepOrder, String outputName) {
            return new Source(name, runId, stepOrder, outputName, null, null, null);
        }

        /** An image the owner uploaded as a run input. */
        public static Source upload(String name, UUID uploadId) {
            return new Source(name, null, 0, null, uploadId, null, null);
        }

        /** A picture or own music kept for a film of the owner; another member's is not found when the run starts. */
        public static Source filmPicture(String name, UUID pictureId) {
            return new Source(name, null, 0, null, null, null, pictureId);
        }

        /**
         * A sound of the product's own set at {@code objectKey} of the media bucket. For server code only: no request
         * of a member names one.
         */
        public static Source stock(String name, String objectKey) {
            return new Source(name, null, 0, null, null, objectKey, null);
        }
    }

    public SystemRunRequest {
        steps = List.copyOf(steps);
        sources = List.copyOf(sources);
        if (steps.isEmpty()) {
            throw new IllegalArgumentException("A run needs at least one step");
        }
        Set<String> names = new HashSet<>();
        for (Source source : sources) {
            if (!names.add(source.name())) {
                throw new IllegalArgumentException("Two sources are named " + source.name());
            }
        }
    }
}
