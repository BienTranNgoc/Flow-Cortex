package com.flowcortex.chat.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.flowcortex.llm.api.LlmChatClient;
import com.flowcortex.llm.api.LlmChatListener;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatOutcome.ToolCall;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.llm.api.LlmTurn;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The decisions and guards of the loop, with a scripted model and a fake {@link ChatTools}. */
class ToolRoundsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ChatSurface SURFACE = ChatSurface.MEMBER_CHAT;
    private static final ToolResult LISTED = new ToolResult("{\"workflows\":[]}", false);
    private static final ToolResult CARD = new ToolResult("{\"proposed\":true}", true);

    private final ChatTools tools = mock(ChatTools.class);
    private final ToolRegistry registry = new ToolRegistry(ChatToolsConfig.builtIn());
    private final SurfaceProfiles profiles = new SurfaceProfiles(registry, ChatToolsConfig.builtInProfiles());
    private final ToolDecider decider = new ToolDecider(registry, profiles);
    private final ToolContext context = new ToolContext(UUID.randomUUID(), UUID.randomUUID(), List.of());
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger roundsLog = (Logger) LoggerFactory.getLogger(ToolRounds.class);

    @BeforeEach
    void capture() {
        logs.start();
        roundsLog.addAppender(logs);
        when(tools.call(any(), eq("find_workflows"), anyString())).thenReturn(LISTED);
    }

    @AfterEach
    void release() {
        roundsLog.detachAppender(logs);
    }

    /** Answers each request with the next scripted list of calls; once the script is spent, with plain text. */
    private static final class Scripted implements LlmChatClient {

        final List<List<ToolCall>> script;
        final List<LlmChatRequest> requests = new ArrayList<>();

        @SafeVarargs
        Scripted(List<ToolCall>... rounds) {
            this.script = List.of(rounds);
        }

        @Override
        public LlmChatOutcome stream(LlmChatRequest request, LlmChatListener listener) {
            requests.add(request);
            List<ToolCall> calls = requests.size() <= script.size() ? script.get(requests.size() - 1) : List.of();
            return new LlmChatOutcome.Finished("m", 10, 5, calls);
        }

        /** The result the model was given for the {@code n}th call (0-based) of the {@code r}th request's replay. */
        JsonNode resultOf(int request, int n) {
            List<LlmTurn> turns = requests.get(request).turns();
            return JSON.readTree(((LlmTurn.FunctionResult) turns.get(1 + 2 * n + 1)).resultJson());
        }
    }

    private static final class Quiet implements LlmChatListener {

        @Override
        public void onText(String chunk) {
        }

        @Override
        public void onToolCall(String name, String argsJson, String providerState) {
        }

        @Override
        public boolean cancelled() {
            return false;
        }
    }

    private static ToolCall call(String name, String args) {
        return new ToolCall(name, args, null);
    }

    private ToolRounds.Result run(LlmChatClient llm) {
        return run(llm, decider);
    }

    private ToolRounds.Result run(LlmChatClient llm, ToolDecider with) {
        LlmChatRequest first = new LlmChatRequest("m", "system", List.of(new LlmTurn.User("hi")),
                profiles.declarations(SURFACE), 0.7, 256, "en", 64);
        return ToolRounds.run(llm, first, tools, with, SURFACE, context, new Quiet(), 6, () -> { });
    }

    private List<String> outcomes() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                .map(line -> line.substring(0, line.indexOf(" surface="))).toList();
    }

    @Test
    void invalidArgumentsGoBackToTheModelWhichFixesThemAndTheTurnContinues() {
        Scripted llm = new Scripted(
                List.of(call("find_workflows", "{\"query\":5}")),
                List.of(call("find_workflows", "{\"query\":\"poster\"}")));

        ToolRounds.Result result = run(llm);

        assertThat(llm.requests).hasSize(3);
        JsonNode problem = llm.resultOf(1, 0);
        assertThat(problem.path("error").asString()).isEqualTo("invalid-arguments");
        assertThat(problem.path("tool").asString()).isEqualTo("find_workflows");
        assertThat(problem.path("problems")).hasSize(1);
        assertThat(problem.path("problems").get(0).path("path").asString()).isEqualTo("$.query");
        assertThat(problem.path("problems").get(0).path("message").asString()).isNotBlank();
        assertThat(llm.resultOf(2, 1).path("workflows")).isEmpty();
        verify(tools, times(1)).call(any(), eq("find_workflows"), eq("{\"query\":\"poster\"}"));
        verify(tools, never()).call(any(), any(), eq("{\"query\":5}"));
        assertThat(result.outcome()).isInstanceOf(LlmChatOutcome.Finished.class);
        assertThat(outcomes()).containsExactly("chat.tool outcome=fix_params", "chat.tool outcome=run");
    }

    @Test
    void aMissingRequiredFieldOfProposeRunNeverReachesTheTool() {
        Scripted llm = new Scripted(List.of(call("propose_run", "{\"inputText\":\"hi\"}")));

        ToolRounds.Result result = run(llm);

        assertThat(llm.resultOf(1, 0).path("problems").get(0).path("path").asString()).isEqualTo("$.workflowId");
        assertThat(result.cardProposed()).isFalse();
        verify(tools, never()).call(any(), eq("propose_run"), any());
    }

    @Test
    void theThirdInvalidCallToOneToolInATurnIsRefusedAndAnyLaterCallToItToo() {
        String bad = "{\"query\":5}";
        Scripted llm = new Scripted(
                List.of(call("find_workflows", bad), call("find_workflows", bad), call("find_workflows", bad),
                        call("find_workflows", "{\"query\":\"valid\"}"), call("run_status", "{}")));

        run(llm);

        assertThat(llm.resultOf(1, 0).path("error").asString()).isEqualTo("invalid-arguments");
        assertThat(llm.resultOf(1, 1).path("error").asString()).isEqualTo("invalid-arguments");
        assertThat(llm.resultOf(1, 2)).isEqualTo(JSON.readTree(
                "{\"error\":\"too-many-invalid-calls\",\"tool\":\"find_workflows\"}"));
        assertThat(llm.resultOf(1, 3).path("error").asString()).isEqualTo("too-many-invalid-calls");
        assertThat(llm.resultOf(1, 4).path("error").asString()).isEqualTo("invalid-arguments");
        verify(tools, never()).call(any(), any(), eq(bad));
        verify(tools, never()).call(any(), eq("find_workflows"), eq("{\"query\":\"valid\"}"));
    }

    @Test
    void theThirteenthCallOfATurnGetsToolCallLimitAndIsNotRun() {
        List<ToolCall> thirteen = new ArrayList<>();
        for (int i = 0; i < 13; i++) {
            thirteen.add(call("find_workflows", "{\"query\":\"q" + i + "\"}"));
        }
        Scripted llm = new Scripted(thirteen);

        run(llm);

        assertThat(llm.resultOf(1, 11).path("workflows")).isEmpty();
        assertThat(llm.resultOf(1, 12).toString()).isEqualTo("{\"error\":\"tool-call-limit\"}");
        verify(tools, times(12)).call(any(), eq("find_workflows"), anyString());
        assertThat(outcomes()).last().isEqualTo("chat.tool outcome=limit");
    }

    @Test
    void anIdenticalCallInATurnReturnsTheEarlierResultAndRunsOnce() {
        Scripted llm = new Scripted(
                List.of(call("find_workflows", "{\"query\":\"a\",\"x\":{\"b\":1,\"c\":2}}")),
                List.of(call("find_workflows", " {\"x\":{\"c\":2,\"b\":1},\"query\":\"a\"}"),
                        call("find_workflows", "{\"query\":\"other\"}")));

        run(llm);

        verify(tools, times(2)).call(any(), eq("find_workflows"), anyString());
        assertThat(llm.resultOf(2, 1)).isEqualTo(llm.resultOf(2, 0));
        assertThat(outcomes()).containsExactly("chat.tool outcome=run", "chat.tool outcome=cached",
                "chat.tool outcome=run");
    }

    @Test
    void aPausingCallStoresItsCardThenEndsTheTurnWithoutAskingTheModelAgain() {
        when(tools.call(any(), eq("propose_run"), anyString())).thenReturn(CARD);
        Scripted llm = new Scripted(List.of(call("propose_run", "{\"workflowId\":\"w\",\"inputText\":\"hi\"}")),
                List.of(call("find_workflows", "{}")));

        ToolRounds.Result result = run(llm);

        assertThat(llm.requests).hasSize(1);
        assertThat(result.cardProposed()).isTrue();
        assertThat(result.limitReached()).isFalse();
        assertThat(result.outcome()).isInstanceOfSatisfying(LlmChatOutcome.Finished.class, finished -> {
            assertThat(finished.toolCalls()).isEmpty();
            assertThat(finished.inputTokens()).isEqualTo(10);
            assertThat(finished.outputTokens()).isEqualTo(5);
        });
        verify(tools, never()).call(any(), eq("find_workflows"), anyString());
        assertThat(outcomes()).containsExactly("chat.tool outcome=pause");
    }

    @Test
    void everyCallAfterAPausingOneInTheSameResponseIsNotRun() {
        when(tools.call(any(), eq("propose_run"), anyString())).thenReturn(CARD);
        Scripted llm = new Scripted(List.of(
                call("propose_run", "{\"workflowId\":\"a\",\"inputText\":\"1\"}"),
                call("find_workflows", "{}"),
                call("propose_run", "{\"workflowId\":\"b\",\"inputText\":\"2\"}")));

        ToolRounds.Result result = run(llm);

        assertThat(result.cardProposed()).isTrue();
        assertThat(llm.requests).hasSize(1);
        verify(tools, times(1)).call(any(), eq("propose_run"), anyString());
        verify(tools, never()).call(any(), eq("find_workflows"), anyString());
        assertThat(outcomes()).containsExactly("chat.tool outcome=pause", "chat.tool outcome=paused",
                "chat.tool outcome=paused");
    }

    @Test
    void aPausingCallThatStoredNoCardDoesNotEndTheTurn() {
        when(tools.call(any(), eq("propose_run"), anyString())).thenReturn(
                new ToolResult("{\"error\":\"chat-card-invalid\",\"reason\":\"workflow_not_visible\"}", false));
        Scripted llm = new Scripted(List.of(call("propose_run", "{\"workflowId\":\"w\",\"inputText\":\"hi\"}")));

        ToolRounds.Result result = run(llm);

        assertThat(llm.requests).hasSize(2);
        assertThat(result.cardProposed()).isFalse();
    }

    @Test
    void aForbiddenToolNameGetsToolNotAllowedAndIsLogged() {
        Scripted llm = new Scripted(List.of(call("start_run", "{\"workflowId\":\"w\"}")));

        run(llm);

        assertThat(llm.resultOf(1, 0).toString()).isEqualTo("{\"error\":\"tool-not-allowed\",\"tool\":\"start_run\"}");
        verify(tools, never()).call(any(), any(), any());
        assertThat(outcomes()).containsExactly("chat.tool outcome=forbidden");
    }

    @Test
    void aSpendToolWithoutAnEstimateIsNotRunAndTheModelIsToldToEstimate() {
        ToolRegistry spending = new ToolRegistry(List.of(new ToolDescriptor("spend_it", "d", "{}", ToolRisk.SPEND,
                true, ToolPermission.MODEL)));
        ToolDecider spendDecider = new ToolDecider(spending, new SurfaceProfiles(spending,
                List.of(new SurfaceProfile(SURFACE, List.of("spend_it"), 6))));
        Scripted llm = new Scripted(List.of(call("spend_it", "{}")));

        run(llm, spendDecider);

        assertThat(llm.resultOf(1, 0).toString()).isEqualTo("{\"error\":\"estimate-required\",\"tool\":\"spend_it\"}");
        verify(tools, never()).call(any(), any(), any());
        assertThat(outcomes()).containsExactly("chat.tool outcome=estimate_required");
    }

    @Test
    void everyDecisionOfARoundIsLoggedWithSurfaceAndTool() {
        Scripted llm = new Scripted(List.of(call("find_workflows", "{}"), call("ghost", "{}")));

        run(llm);

        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage).containsExactly(
                "chat.tool outcome=run surface=MEMBER_CHAT tool=find_workflows",
                "chat.tool outcome=unknown surface=MEMBER_CHAT tool=ghost");
    }
}
