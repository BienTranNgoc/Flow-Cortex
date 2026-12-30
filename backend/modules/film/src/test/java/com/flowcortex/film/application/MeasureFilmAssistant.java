package com.flowcortex.film.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import com.flowcortex.film.application.AssistantCases.Case;
import com.flowcortex.film.application.AssistantChoices.Choice;
import com.flowcortex.film.application.AssistantReport.Row;
import com.flowcortex.film.application.AssistantScore.Got;
import com.flowcortex.film.application.AssistantScore.Picked;
import com.flowcortex.film.application.FilmAssistant.Answer;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.infrastructure.AssistantUsageStore;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.LlmTextCosts;
import com.flowcortex.llm.gateway.OutputTokenPolicy;
import com.flowcortex.llm.gateway.SlotGateway;
import com.flowcortex.llm.gateway.SlotTelemetry;
import com.flowcortex.llm.gemini.GeminiModelPort;
import com.flowcortex.llm.gemini.GeminiProperties;
import com.flowcortex.llm.gemini.GeminiSlotProperties;
import com.flowcortex.settings.api.SettingRead;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.web.LocalizedStatusException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Measures how well a model serves the film assistant on the cases of {@link AssistantCases}. It costs money, so it is
 * started by hand (the Gradle task {@code measureFilmAssistant}, the workflow {@code film-assistant-measure}), and
 * without {@code MEASURE_PAID=true} it only prints its plan.
 *
 * <p>Asked is {@link FilmAssistant} itself, through the gateway and the Gemini port, with the slot settings the
 * application ships with. In place of the database stand a film in memory and limits that let everything pass.
 */
public final class MeasureFilmAssistant {

    /** USD for a million tokens; thinking is paid as output. */
    record Price(String in, String out) {

        BigDecimal of(long tokensIn, long tokensOut) {
            return new BigDecimal(in).multiply(BigDecimal.valueOf(tokensIn))
                    .add(new BigDecimal(out).multiply(BigDecimal.valueOf(tokensOut))).movePointLeft(6);
        }
    }

    /**
     * The provider's price page, read 2026-12-28. {@code gemini-3.8-flash} stands with its price from 2027-01-01, twice
     * the one before.
     */
    static final Map<String, Price> PRICES = new TreeMap<>(Map.of(
            "gemini-3.5-flash-lite", new Price("0.30", "2.50"),
            "gemini-3.8-flash", new Price("1.50", "7.50")));

    /** So many calls without an answer in a row end the turn of a model: a wrong key or a provider that is down. */
    static final int SILENT = 5;
    /** Few, so that the provider's limit for a minute is not what is measured. */
    static final int AT_ONCE = 4;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** Gradle runs both this program and the tests in the folder of the module. */
    private static final Path SETTINGS = Path.of("../../boot/app/src/main/resources/application.yml");
    private static final Path OUT = Path.of("build/film-assistant");

    /** A question as it went out and what came back. */
    record Asked(LlmSlotRequest request, Got got) {
    }

    record Tokens(long in, long out) {
    }

    /** Reads the tokens of each answer, thinking included: the application counts an answer without it. */
    static final class Meter implements ClientHttpRequestInterceptor {

        /** Of the last call; {@code null} when it brought no count. */
        volatile Tokens tokens;

        @Override
        public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
                throws IOException {
            ClientHttpResponse response = execution.execute(request, body);
            // The provider does not charge for a request it answers with an error.
            tokens = response.getStatusCode().is2xxSuccessful() ? told(response.getBody().readAllBytes())
                    : new Tokens(0, 0);
            return response;
        }

        private static Tokens told(byte[] answer) {
            try {
                JsonNode usage = JSON.readTree(answer).path("usageMetadata");
                return usage.path("promptTokenCount").isNumber() ? new Tokens(usage.path("promptTokenCount").asLong(),
                        usage.path("candidatesTokenCount").asLong(0) + usage.path("thoughtsTokenCount").asLong(0))
                        : null;
            } catch (JacksonException unreadable) {
                return null;
            }
        }
    }

    private MeasureFilmAssistant() {
    }

    public static void main(String[] args) throws IOException {
        Map<String, String> env = System.getenv();
        String wanted = env.getOrDefault("MEASURE_MODELS", "both");
        List<String> models = wanted.equals("both") ? List.copyOf(PRICES.keySet()) : List.of(wanted);
        if (!PRICES.keySet().containsAll(models)) {
            throw new IllegalArgumentException("MEASURE_MODELS is both or one of " + PRICES.keySet());
        }
        BigDecimal ceiling = new BigDecimal(env.getOrDefault("MEASURE_MAX_USD", "2"));
        if (ceiling.signum() <= 0) {
            throw new IllegalArgumentException("MEASURE_MAX_USD must be above 0");
        }
        ((ch.qos.logback.classic.Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME))
                .setLevel(Level.WARN);
        AssistantCases cases = AssistantCases.read();
        if (!cases.mistakes().isEmpty()) {
            throw new IllegalStateException(String.join("\n", cases.mistakes()));
        }
        for (String model : models) {
            // Before anything is paid: the settings can be read and lead to this model.
            if (!gateway(settings(model, "no key"), new Meter()).canServe(FilmAssistant.SLOT)) {
                throw new IllegalStateException("The slot of the assistant cannot reach " + model);
            }
        }
        List<LlmSlotRequest> requests = requests(cases);
        String plan = plan(models, requests, ceiling);
        System.out.println(plan);
        Files.createDirectories(OUT);
        Files.writeString(OUT.resolve("summary.md"), plan);
        if (!"true".equals(env.get("MEASURE_PAID"))) {
            LlmSlotRequest example = requests.getFirst();
            System.out.println("No call was made. One request:\n\n" + example.systemInstruction() + "\n\n"
                    + example.userText() + "\n\n" + example.responseSchemaJson());
            return;
        }
        String key = env.getOrDefault("GEMINI_API_KEY", "");
        if (key.isBlank()) {
            throw new IllegalStateException("GEMINI_API_KEY is not set");
        }
        try {
            measure(cases.all(), requests, models, ceiling, model -> line(cases, model, key),
                    (rows, note) -> write(plan, cases, rows, note));
        } catch (RuntimeException e) {
            // Without its message, which may hold what was sent.
            throw new IllegalStateException("Stopped by " + e.getClass().getName() + " at "
                    + Arrays.stream(e.getStackTrace()).limit(5).toList());
        }
    }

    @FunctionalInterface
    interface Written {
        void now(List<Row> rows, String note);
    }

    /** Asks one case and tells what it cost, {@code most} when the provider told nothing. */
    @FunctionalInterface
    interface Line {
        Row ask(Case it, BigDecimal most);
    }

    private record Done(Line line, BigDecimal most, Row row) {
    }

    /**
     * One model after the other, up to {@link #AT_ONCE} calls at once, none repeated. A call starts only when the money
     * spent, the most each running call can cost and the most it can cost itself stay within the ceiling. What was
     * paid for is written after each.
     *
     * @param lines opens a line to a model; a line carries one call at a time
     */
    static void measure(List<Case> all, List<LlmSlotRequest> requests, List<String> models, BigDecimal ceiling,
            Function<String, Line> lines, Written written) {
        List<Row> rows = new ArrayList<>();
        StringBuilder note = new StringBuilder();
        BigDecimal spent = BigDecimal.ZERO;
        try (ExecutorService threads = Executors.newFixedThreadPool(AT_ONCE)) {
            CompletionService<Done> calls = new ExecutorCompletionService<>(threads);
            for (String model : models) {
                Deque<Line> free = new ArrayDeque<>();
                for (int i = 0; i < AT_ONCE; i++) {
                    free.add(lines.apply(model));
                }
                BigDecimal held = BigDecimal.ZERO;
                boolean room = true;
                int next = 0;
                int silent = 0;
                do {
                    while (!free.isEmpty() && next < all.size() && silent < SILENT) {
                        BigDecimal most = most(model, requests.get(next));
                        room = spent.add(held).add(most).compareTo(ceiling) <= 0;
                        if (!room) {
                            break;
                        }
                        held = held.add(most);
                        Case it = all.get(next++);
                        Line line = free.remove();
                        calls.submit(() -> new Done(line, most, line.ask(it, most)));
                    }
                    if (free.size() < AT_ONCE) {
                        Done done = first(calls);
                        free.add(done.line());
                        held = held.subtract(done.most());
                        room = true;
                        Row row = done.row();
                        spent = spent.add(row.usd());
                        rows.add(row);
                        System.out.println(model + " " + row.it().id() + " " + row.millis() + " ms " + row.faults()
                                + (row.answered() ? "" : " " + row.got().trouble()) + ", spent at most "
                                + rounded(spent));
                        if (silent < SILENT) {
                            silent = row.answered() ? 0 : silent + 1;
                            if (silent == SILENT) {
                                note.append("\nNo more calls to ").append(model).append(" after ")
                                        .append(row.it().id()).append(": ").append(SILENT)
                                        .append(" without an answer in a row.\n");
                            }
                        }
                        written.now(rows, note.toString());
                    }
                } while (free.size() < AT_ONCE || room && next < all.size() && silent < SILENT);
                if (!room && silent < SILENT) {
                    note.append("\nStopped before ").append(all.get(next).id()).append(" of ").append(model)
                            .append(": one more call could pass the ceiling.\n");
                    written.now(rows, note.toString());
                    return;
                }
            }
        }
    }

    /** The call that ends first. */
    private static Done first(CompletionService<Done> calls) {
        try {
            return calls.take().get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted");
        } catch (ExecutionException e) {
            throw e.getCause() instanceof RuntimeException failed ? failed : new IllegalStateException(e.getCause());
        }
    }

    /** A line of its own meter: the gateway may send a call from another thread than the one that asks. */
    private static Line line(AssistantCases cases, String model, String key) {
        Meter meter = new Meter();
        SlotGateway gateway = gateway(settings(model, key), meter);
        return (it, most) -> {
            meter.tokens = null;
            long started = System.nanoTime();
            Got got = ask(cases, it, gateway::generateJson).got();
            long millis = Duration.ofNanos(System.nanoTime() - started).toMillis();
            Tokens tokens = "UNREACHABLE".equals(got.trouble()) ? new Tokens(0, 0) : meter.tokens;
            BigDecimal usd = tokens == null ? most : PRICES.get(model).of(tokens.in(), tokens.out());
            return new Row(model, it, got, AssistantScore.of(it, got), millis, tokens == null ? 0 : tokens.in(),
                    tokens == null ? 0 : tokens.out(), usd, tokens != null);
        };
    }

    /** What each case sends, without sending it. */
    static List<LlmSlotRequest> requests(AssistantCases cases) {
        return cases.all().stream()
                .map(it -> ask(cases, it, request -> new LlmJsonResult.Blocked("not sent")).request()).toList();
    }

    private static void write(String plan, AssistantCases cases, List<Row> rows, String note) {
        try {
            Files.writeString(OUT.resolve("summary.md"), plan + note + AssistantReport.summary(cases, rows));
            Files.writeString(OUT.resolve("answers.md"), AssistantReport.answers(rows));
        } catch (IOException e) {
            throw new IllegalStateException("The report cannot be written");
        }
    }

    /** Asks the assistant one case; {@code model} answers what it sends. */
    static Asked ask(AssistantCases cases, Case it, Function<LlmSlotRequest, LlmJsonResult> model) {
        Film.Content content = cases.content(it);
        FilmView view = ViewedFilms.of(content, true);
        FilmService films = mock(FilmService.class);
        when(films.get(any(), any())).thenReturn(content);
        FilmViews views = mock(FilmViews.class);
        when(views.of(any())).thenReturn(view);
        AssistantUsageStore usage = mock(AssistantUsageStore.class);
        when(usage.count(any(), any(), anyInt())).thenReturn(true);
        Settings settings = mock(Settings.class);
        when(settings.get(FilmAskSettings.PER_DAY))
                .thenReturn(new SettingRead<>(Integer.MAX_VALUE, Integer.MAX_VALUE, SettingSource.CONFIGURED));
        RateLimiters limiters = mock(RateLimiters.class);
        RateLimiter open = mock(RateLimiter.class);
        when(limiters.named(FilmAskSettings.MINUTE)).thenReturn(open);
        AtomicReference<LlmSlotRequest> sent = new AtomicReference<>();
        AtomicReference<LlmJsonResult> came = new AtomicReference<>();
        LlmSlots llm = mock(LlmSlots.class);
        when(llm.canServe(FilmAssistant.SLOT)).thenReturn(true);
        when(llm.generateJson(any(LlmSlotRequest.class))).thenAnswer(call -> {
            sent.set(call.getArgument(0));
            came.set(model.apply(sent.get()));
            return came.get();
        });
        FilmAssistant assistant = new FilmAssistant(films, views, usage, llm, mock(LlmTextCosts.class), settings,
                limiters, Clock.fixed(Films.NOW, ZoneOffset.UTC));
        try {
            Answer answer = assistant.ask(content.film().ownerId(), content.film().id(), it.asked(content));
            return new Asked(sent.get(), got(answer, came.get(), AssistantChoices.of(view)));
        } catch (LocalizedStatusException unavailable) {
            String trouble = switch (came.get()) {
                case null -> "ERROR";
                case LlmJsonResult.Answered answered -> "UNREADABLE";
                case LlmJsonResult.Blocked blocked -> "BLOCKED";
                case LlmJsonResult.Failed failed -> failed.kind().name();
            };
            return new Asked(sent.get(), new Got(trouble, "", List.of(), List.of()));
        }
    }

    private static Got got(Answer answer, LlmJsonResult came, List<Choice> choices) {
        List<Picked> picks = answer.proposals().stream().map(proposal -> {
            Choice choice = choices.stream()
                    .filter(it -> it.kind() == proposal.kind() && Objects.equals(it.id(), proposal.id()))
                    .findFirst().orElseThrow();
            return new Picked(choice.name(), proposal.words() == null ? choice.inUse() : proposal.words());
        }).toList();
        // The page is only told that something was left out; the reasons come from the same reading.
        List<String> dropped = AssistantAnswer.read(((LlmJsonResult.Answered) came).json(), choices).orElseThrow()
                .drops().stream().map(Object::toString).toList();
        return new Got(null, answer.reply(), picks, dropped);
    }

    static Map<String, Object> settings(String model, String key) {
        return Map.of("GEMINI_API_KEY", key, "FLOWCORTEX_FILM_ASSISTANT_MODELS", model);
    }

    /**
     * The gateway as the application builds it, but for the registry, the cooldown and the other providers.
     *
     * @param variables what the environment sets beside the shipped {@code application.yml}
     */
    static SlotGateway gateway(Map<String, Object> variables, Meter meter) {
        StandardEnvironment shipped = new StandardEnvironment();
        shipped.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        shipped.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        shipped.getPropertySources().addFirst(new MapPropertySource("measure", variables));
        try {
            new YamlPropertySourceLoader().load("application", new FileSystemResource(SETTINGS))
                    .forEach(shipped.getPropertySources()::addLast);
        } catch (IOException e) {
            throw new IllegalStateException("The settings of the application cannot be read");
        }
        Binder binder = Binder.get(shipped);
        GeminiProperties properties = binder.bind("flowcortex.llm.gemini", GeminiProperties.class).get();
        GeminiSlotProperties slots = binder.bind("flowcortex.llm.gemini", GeminiSlotProperties.class).get();
        HttpClient http = HttpClient.newBuilder().connectTimeout(properties.connectTimeout())
                .version(HttpClient.Version.HTTP_1_1).build();
        GeminiModelPort port = new GeminiModelPort(properties, slots, timeout -> {
            JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
            requests.setReadTimeout(timeout);
            // Buffered, so that the meter and the port can both read the answer.
            return RestClient.builder().requestFactory(new BufferingClientHttpRequestFactory(requests))
                    .requestInterceptor(meter).build();
        });
        return new SlotGateway(slots, port, Thread::sleep,
                new SlotTelemetry(new SimpleMeterRegistry(), ObservationRegistry.NOOP), asked -> Map.of());
    }

    private static String plan(List<String> models, List<LlmSlotRequest> requests, BigDecimal ceiling) {
        StringBuilder text = new StringBuilder("## Film assistant, measured\n\nCalls planned: "
                + models.size() * requests.size() + ", up to " + AT_ONCE + " at once, none repeated. Ceiling: "
                + ceiling.toPlainString() + " USD: no call starts that could pass it.\n\n"
                + "| Model | Calls | USD expected | USD if every answer had the greatest length |\n|---|---|---|---|\n");
        for (String model : models) {
            text.append("| ").append(model).append(" | ").append(requests.size()).append(" | ")
                    .append(rounded(requests.stream().map(request -> expected(model, request))
                            .reduce(BigDecimal.ZERO, BigDecimal::add)))
                    .append(" | ").append(rounded(requests.stream().map(request -> most(model, request))
                            .reduce(BigDecimal.ZERO, BigDecimal::add))).append(" |\n");
        }
        return text.append("\nExpected is a guess: 3 characters for a token in, 900 tokens out.\n").toString();
    }

    private static BigDecimal expected(String model, LlmSlotRequest request) {
        return PRICES.get(model).of(told(request).length() / 3, 900);
    }

    /** The most a call can cost: a token is at least one byte, and an answer ends at the limit the port sets. */
    static BigDecimal most(String model, LlmSlotRequest request) {
        return PRICES.get(model).of(told(request).getBytes(StandardCharsets.UTF_8).length,
                OutputTokenPolicy.jsonCap(model));
    }

    private static String told(LlmSlotRequest request) {
        return request.systemInstruction() + request.userText() + request.responseSchemaJson();
    }

    private static String rounded(BigDecimal usd) {
        return usd.setScale(3, RoundingMode.UP).toPlainString();
    }
}
