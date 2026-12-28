package com.flowcortex.media.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.flowcortex.media.application.MediaProperties;
import com.flowcortex.media.api.MediaCapability;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;

class MediaTopologyConfigTest {

    private static MediaProperties properties() {
        Map<String, Duration> runtimes = Arrays.stream(MediaCapability.values())
                .collect(Collectors.toMap(MediaCapability::value, ignored -> Duration.ofMinutes(5)));
        return new MediaProperties(
                true,
                Duration.ofMinutes(30),
                runtimes,
                Duration.ofMinutes(20),
                Duration.ofMinutes(2),
                Duration.ofMinutes(5),
                Duration.ofMinutes(10),
                Duration.ofMinutes(15),
                Duration.ofMinutes(15),
                new MediaProperties.Upload(10_000_000, 10_000_000, 10_000_000, List.of("jpg"), List.of("jpg"),
                        Duration.ofMinutes(15), new MediaProperties.Upload.ContentCheck(true)),
                new MediaProperties.S3(null, null, "us-east-1", true, "uploads", "media", null, null,
                        Duration.ofSeconds(30), Duration.ofSeconds(10), Duration.ofMinutes(2)));
    }

    @Test
    void declaresTheRenderLaneLikeTheDefaultJobQueue() {
        Declarables topology = new MediaTopologyConfig().mediaTopology(properties());

        Queue render = topology.getDeclarablesByType(Queue.class).stream()
                .filter(queue -> queue.getName().equals("media.render.jobs"))
                .findFirst()
                .orElseThrow();
        assertThat(render.getArguments())
                .containsOnly(
                        Map.entry("x-queue-type", "quorum"),
                        Map.entry("x-delivery-limit", 3),
                        Map.entry("x-dead-letter-exchange", "media.dlx"),
                        Map.entry("x-consumer-timeout", Duration.ofMinutes(20).toMillis()));
        assertThat(topology.getDeclarablesByType(Queue.class))
                .extracting(Queue::getName)
                .contains("media.render.jobs.dlq");
        assertThat(topology.getDeclarablesByType(Binding.class))
                .extracting(Binding::getDestination, Binding::getExchange, Binding::getRoutingKey)
                .contains(
                        tuple("media.render.jobs", "media", "render.job"),
                        tuple("media.render.jobs.dlq", "media.dlx", "render.job"),
                        tuple("media.jobs", "media", "job"));
    }

    @Test
    void declaresTheFetchLaneLikeTheDefaultJobQueue() {
        Declarables topology = new MediaTopologyConfig().mediaTopology(properties());

        assertThat(argumentsOf(topology, "media.fetch.jobs")).isEqualTo(argumentsOf(topology, "media.jobs"));
        assertThat(topology.getDeclarablesByType(Queue.class))
                .extracting(Queue::getName)
                .contains("media.fetch.jobs.dlq");
        assertThat(topology.getDeclarablesByType(Binding.class))
                .extracting(Binding::getDestination, Binding::getExchange, Binding::getRoutingKey)
                .contains(
                        tuple("media.fetch.jobs", "media", "fetch.job"),
                        tuple("media.fetch.jobs.dlq", "media.dlx", "fetch.job"));
    }

    @Test
    void declaresTheAudioLaneLikeTheDefaultJobQueue() {
        Declarables topology = new MediaTopologyConfig().mediaTopology(properties());

        assertThat(argumentsOf(topology, "media.audio.jobs")).isEqualTo(argumentsOf(topology, "media.jobs"));
        assertThat(topology.getDeclarablesByType(Queue.class))
                .extracting(Queue::getName)
                .contains("media.audio.jobs.dlq");
        assertThat(topology.getDeclarablesByType(Binding.class))
                .extracting(Binding::getDestination, Binding::getExchange, Binding::getRoutingKey)
                .contains(
                        tuple("media.audio.jobs", "media", "audio.job"),
                        tuple("media.audio.jobs.dlq", "media.dlx", "audio.job"));
    }

    @Test
    void eachLaneCapabilityIsRoutedToItsOwnLaneAndEveryOtherOneToTheDefault() {
        for (MediaCapability capability : MediaCapability.values()) {
            String expected = switch (capability) {
                case SEPARATE_AUDIO, TRANSCRIBE, COMPOSE_SALES_DUB, HEAR_SPEECH -> "audio.job";
                case FETCH_VIDEO -> "fetch.job";
                case CLEAN_OVERLAY, DERIVE, REFRAME -> "overlay.job";
                case RENDER_VIDEO, COMPOSE_DUB, STILL, FLIP, GRADE_MATCH, CONCAT_VIDEO, CAPTION_BURN -> "render.job";
                default -> "job";
            };
            assertThat(MediaTopologyConfig.mediaJobKey(capability)).as(capability.value()).isEqualTo(expected);
        }
    }

    @Test
    void aCapabilityWithoutALaneLandsOnTheDefaultQueue() {
        for (MediaCapability capability : List.of(MediaCapability.INSPECT, MediaCapability.CONTACT_SHEET,
                MediaCapability.DETECT_SHOTS, MediaCapability.CLIP_FRAMES)) {
            assertThat(MediaTopologyConfig.mediaJobKey(capability)).as(capability.value()).isEqualTo("job");
        }
    }

    @Test
    void declaresTheOverlayLaneLikeTheDefaultJobQueue() {
        Declarables topology = new MediaTopologyConfig().mediaTopology(properties());

        assertThat(argumentsOf(topology, "media.overlay.jobs")).containsOnly(
                Map.entry("x-queue-type", "quorum"),
                Map.entry("x-delivery-limit", 3),
                Map.entry("x-dead-letter-exchange", "media.dlx"),
                Map.entry("x-consumer-timeout", Duration.ofMinutes(20).toMillis()));
        assertThat(topology.getDeclarablesByType(Queue.class))
                .extracting(Queue::getName)
                .contains("media.overlay.jobs.dlq");
        assertThat(topology.getDeclarablesByType(Binding.class))
                .extracting(Binding::getDestination, Binding::getExchange, Binding::getRoutingKey)
                .contains(
                        tuple("media.overlay.jobs", "media", "overlay.job"),
                        tuple("media.overlay.jobs.dlq", "media.dlx", "overlay.job"));
    }

    private static Map<String, Object> argumentsOf(Declarables topology, String name) {
        return topology.getDeclarablesByType(Queue.class).stream()
                .filter(queue -> queue.getName().equals(name))
                .findFirst()
                .orElseThrow()
                .getArguments();
    }

    @Test
    void declaresIndependentProviderQueuesAndDeadLetterExchange() {
        Map<String, Duration> runtimes = Arrays.stream(MediaCapability.values())
                .collect(Collectors.toMap(MediaCapability::value, ignored -> Duration.ofMinutes(5)));
        MediaProperties properties = new MediaProperties(
                true,
                Duration.ofMinutes(30),
                runtimes,
                Duration.ofMinutes(20),
                Duration.ofMinutes(2),
                Duration.ofMinutes(5),
                Duration.ofMinutes(10),
                Duration.ofMinutes(15),
                Duration.ofMinutes(15),
                new MediaProperties.Upload(10_000_000, 10_000_000, 10_000_000, List.of("jpg"), List.of("jpg"),
                        Duration.ofMinutes(15), new MediaProperties.Upload.ContentCheck(true)),
                new MediaProperties.S3(
                        null,
                        null,
                        "us-east-1",
                        true,
                        "uploads",
                        "media",
                        null,
                        null,
                        Duration.ofSeconds(30),
                        Duration.ofSeconds(10),
                        Duration.ofMinutes(2)));

        Declarables topology = new MediaTopologyConfig().mediaTopology(properties);

        assertThat(topology.getDeclarablesByType(DirectExchange.class))
                .extracting(DirectExchange::getName)
                .contains("media", "media.dlx", "provider", "provider.dlx");
        assertThat(topology.getDeclarablesByType(Queue.class))
                .extracting(Queue::getName)
                .contains(
                        "provider.unrouted",
                        "provider.jobs",
                        "provider.video.jobs",
                        "provider.control",
                        "provider.results",
                        "provider.progress",
                        "provider.jobs.dlq",
                        "provider.video.jobs.dlq",
                        "provider.control.dlq",
                        "provider.results.dlq",
                        "provider.progress.dlq");

        for (String name : List.of("provider.jobs", "provider.video.jobs")) {
            Queue jobs = topology.getDeclarablesByType(Queue.class).stream()
                    .filter(queue -> queue.getName().equals(name))
                    .findFirst()
                    .orElseThrow();
            assertThat(jobs.getArguments()).as(name)
                    .containsOnly(
                            Map.entry("x-queue-type", "quorum"),
                            Map.entry("x-delivery-limit", 3),
                            Map.entry("x-dead-letter-exchange", "provider.dlx"),
                            Map.entry("x-consumer-timeout", Duration.ofMinutes(20).toMillis()));
        }
        assertThat(topology.getDeclarablesByType(Binding.class))
                .extracting(Binding::getDestination, Binding::getExchange, Binding::getRoutingKey)
                .contains(
                        tuple("provider.jobs", "provider", "job"),
                        tuple("provider.video.jobs", "provider", "video.job"),
                        tuple("provider.control", "provider", "control"),
                        tuple("provider.jobs.dlq", "provider.dlx", "job"),
                        tuple("provider.video.jobs.dlq", "provider.dlx", "video.job"),
                        tuple("provider.control.dlq", "provider.dlx", "control"));
    }

    @Test
    void onlyVideoClipsAreRoutedToTheVideoQueue() {
        assertThat(MediaTopologyConfig.providerJobKey("generate_video")).isEqualTo("video.job");
        for (String capability : List.of("generate_script", "generate_storyboard", "generate_speech")) {
            assertThat(MediaTopologyConfig.providerJobKey(capability)).as(capability).isEqualTo("job");
        }
    }
}
