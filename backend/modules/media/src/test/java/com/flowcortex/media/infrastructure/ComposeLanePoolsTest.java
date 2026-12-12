package com.flowcortex.media.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.media.api.MediaCapability;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Every capability the backend routes to a lane must have a compose service whose pool consumes that
 * lane's queue and lists the capability. A capability on a lane nobody consumes sits in the queue
 * forever, so this reads {@code docker-compose.yml} and checks the pools against
 * {@link MediaTopologyConfig#mediaJobKey}.
 */
class ComposeLanePoolsTest {

    /** The queue each job routing key is bound to; {@code media.jobs} is the default lane. */
    private static final Map<String, String> QUEUE_BY_KEY = Map.of(
            MediaTopologyConfig.JOB_KEY, MediaTopologyConfig.JOBS,
            MediaTopologyConfig.RENDER_JOB_KEY, MediaTopologyConfig.RENDER_JOBS,
            MediaTopologyConfig.AUDIO_JOB_KEY, MediaTopologyConfig.AUDIO_JOBS,
            MediaTopologyConfig.FETCH_JOB_KEY, MediaTopologyConfig.FETCH_JOBS,
            MediaTopologyConfig.OVERLAY_JOB_KEY, MediaTopologyConfig.OVERLAY_JOBS);

    private static String compose;

    @BeforeAll
    static void loadCompose() throws IOException {
        String dir = Objects.requireNonNull(System.getProperty("flowcortex.contracts.dir"),
                "system property flowcortex.contracts.dir is not set (see modules/media/build.gradle.kts)");
        compose = Files.readString(Path.of(dir).getParent().resolve("docker-compose.yml"));
    }

    @Test
    void everyCapabilityHasAPoolOnItsLane() {
        assertThat(problems(compose)).isEmpty();
    }

    @Test
    void aCapabilityRemovedFromItsPoolIsNamed() {
        String without = compose.replace("compose_dub,still,flip", "compose_dub,flip");
        assertThat(without).isNotEqualTo(compose);

        assertThat(problems(without)).singleElement().asString()
                .contains("still").contains("media.render.jobs");
    }

    @Test
    void aMissingOverlayWorkerIsNamed() {
        String without = compose.replace("MEDIA_QUEUE: media.overlay.jobs", "MEDIA_QUEUE: media.audio.jobs");
        assertThat(without).isNotEqualTo(compose);

        assertThat(problems(without)).isNotEmpty()
                .allSatisfy(problem -> assertThat(problem).contains("media.overlay.jobs"));
    }

    /** One line per capability that no compose service consumes on the lane the backend publishes it to. */
    @SuppressWarnings("unchecked")
    private static List<String> problems(String composeYaml) {
        Map<String, Object> services = (Map<String, Object>) ((Map<String, Object>) new Yaml().load(composeYaml))
                .get("services");
        // queue -> capabilities its pools accept; null set means the pool accepts every capability
        Map<String, List<Set<String>>> pools = new LinkedHashMap<>();
        services.values().forEach(service -> {
            Map<String, Object> definition = (Map<String, Object>) service;
            if (!isMediaWorker(definition)) {
                return;
            }
            Map<String, Object> environment = (Map<String, Object>) definition.get("environment");
            Object queue = environment.get("MEDIA_QUEUE");
            Object capabilities = environment.get("WORKER_CAPABILITIES");
            String lane = queue == null ? MediaTopologyConfig.JOBS : String.valueOf(queue).trim();
            Set<String> accepted = capabilities == null || String.valueOf(capabilities).isBlank()
                    ? null
                    : Arrays.stream(String.valueOf(capabilities).split(","))
                            .map(String::trim).collect(Collectors.toSet());
            pools.computeIfAbsent(lane, key -> new ArrayList<>()).add(accepted);
        });

        List<String> problems = new ArrayList<>();
        for (MediaCapability capability : MediaCapability.values()) {
            String queue = QUEUE_BY_KEY.get(MediaTopologyConfig.mediaJobKey(capability));
            boolean consumed = pools.getOrDefault(queue, List.of()).stream()
                    .anyMatch(accepted -> accepted == null || accepted.contains(capability.value()));
            if (!consumed) {
                problems.add("no compose service consumes " + queue + " with capability " + capability.value());
            }
        }
        return problems;
    }

    /** A media worker is a service built on one of the media worker's image targets. */
    private static boolean isMediaWorker(Map<String, Object> service) {
        return service.get("build") instanceof Map<?, ?> build
                && build.get("target") instanceof String target
                && Set.of("media-runtime", "audio-runtime", "overlay-runtime").contains(target);
    }
}
