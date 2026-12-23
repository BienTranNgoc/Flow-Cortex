package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.llm.api.image.ImageGeneration;
import com.flowcortex.llm.image.ImageGenerationService;
import com.flowcortex.llm.image.selfhost.SelfhostImageAdapter;
import com.flowcortex.llm.image.selfhost.SelfhostImageRegisteredProvider;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * An {@code image.gen} step on {@code flux-schnell} through the real self-hosted adapter and dispatcher, against a
 * stand-in for the image server over real HTTP.
 */
class ImageGenSelfhostStepTest {

    private static final String CONFIG = "{\"model\":\"flux-schnell\",\"aspectRatio\":\"16:9\",\"numImages\":2}";

    private final ObjectMapper json = new ObjectMapper();
    private final ImageGenFixtures fixtures = new ImageGenFixtures();
    private final List<String> requests = new CopyOnWriteArrayList<>();

    private HttpServer server;
    private byte[] png;
    private volatile boolean tunnelOffline;

    @BeforeEach
    void startServer() throws IOException {
        BufferedImage canvas = new BufferedImage(1344, 768, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(canvas, "png", out);
        png = out.toByteArray();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::answer);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private void answer(HttpExchange exchange) throws IOException {
        requests.add(exchange.getRequestURI().getPath() + " " + new String(exchange.getRequestBody().readAllBytes(),
                StandardCharsets.UTF_8));
        String image = "{\"b64_json\":\"" + Base64.getEncoder().encodeToString(png) + "\"}";
        byte[] body = ("{\"created\":1,\"data\":[" + image + "," + image + "]}").getBytes(StandardCharsets.UTF_8);
        int status = 200;
        String type = "application/json";
        if (tunnelOffline) {
            body = "<html>ERR_NGROK_3200 The endpoint is offline.</html>".getBytes(StandardCharsets.UTF_8);
            status = 404;
            type = "text/html";
        }
        exchange.getResponseHeaders().add("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private ImageGenStepExecutor executorFor(String baseUrl) {
        ImageGeneration port = new ImageGenerationService(
                List.of(new SelfhostImageAdapter(baseUrl, Duration.ofSeconds(5))),
                List.of(new SelfhostImageRegisteredProvider(baseUrl)), Duration.ofSeconds(600));
        return new ImageGenStepExecutor(port, fixtures.media, new ImageGenProperties(41943040L), DubFixtures.dub(),
                fixtures.others);
    }

    @Test
    void twoSixteenByNineImagesAreStoredAsTwoPngsOf1344By768() throws Exception {
        ImageGenStepExecutor executor = executorFor("http://127.0.0.1:" + server.getAddress().getPort());

        String output = executor.execute(fixtures.context(CONFIG, "a red fox"));

        assertThat(requests).hasSize(1);
        JsonNode sent = json.readTree(requests.get(0).substring(requests.get(0).indexOf(' ') + 1));
        assertThat(sent.path("model").asText()).isEqualTo("flux-schnell");
        assertThat(sent.path("size").asText()).isEqualTo("1344x768");
        assertThat(sent.path("n").asInt()).isEqualTo(2);
        ArgumentCaptor<String> names = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> types = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<byte[]> bytes = ArgumentCaptor.forClass(byte[].class);
        verify(fixtures.media, org.mockito.Mockito.times(2)).putStepOutput(eq(fixtures.runId), eq(3), eq(1),
                names.capture(), types.capture(), bytes.capture());
        assertThat(names.getAllValues()).containsExactly("image-1.png", "image-2.png");
        assertThat(types.getAllValues()).containsOnly("image/png");
        for (byte[] stored : bytes.getAllValues()) {
            BufferedImage read = ImageIO.read(new ByteArrayInputStream(stored));
            assertThat(read.getWidth()).isEqualTo(1344);
            assertThat(read.getHeight()).isEqualTo(768);
        }
        JsonNode tree = json.readTree(output);
        assertThat(tree.path("model").asText()).isEqualTo("flux-schnell");
        assertThat(tree.path("provider").asText()).isEqualTo("selfhost-image");
        assertThat(tree.path("count").asInt()).isEqualTo(2);
    }

    @Test
    void anOfflineTunnelAnswering404FailsTheStepWithTheUnavailableMessage() {
        tunnelOffline = true;
        ImageGenStepExecutor executor = executorFor("http://127.0.0.1:" + server.getAddress().getPort());

        StepFailedException failed = null;
        try {
            executor.execute(fixtures.context(CONFIG, "a red fox"));
        } catch (StepFailedException e) {
            failed = e;
        }

        assertThat(failed).isNotNull();
        assertThat(failed.code()).isEqualTo("provider_unavailable");
        assertThat(failed.getMessage())
                .isEqualTo("The image service isn't answering right now. Try again in a few minutes.");
    }

    @Test
    void aServerThatIsDownFailsTheStepProviderUnavailable() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }
        ImageGenStepExecutor executor = executorFor("http://127.0.0.1:" + closedPort);

        StepFailedException failed = null;
        try {
            executor.execute(fixtures.context(CONFIG, "a red fox"));
        } catch (StepFailedException e) {
            failed = e;
        }

        assertThat(failed).isNotNull();
        assertThat(failed.code()).isEqualTo("provider_unavailable");
        org.mockito.Mockito.verify(fixtures.media, org.mockito.Mockito.never())
                .putStepOutput(any(), anyInt(), anyInt(), any(), any(), any());
    }
}
