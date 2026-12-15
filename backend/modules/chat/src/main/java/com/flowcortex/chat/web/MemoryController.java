package com.flowcortex.chat.web;

import com.flowcortex.chat.config.ChatMemorySwitch;
import com.flowcortex.chat.memory.MemoryFactStore;
import com.flowcortex.chat.memory.MemoryFactStore.Fact;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/chat/memory} — what Nodi remembers about the signed-in member. Not gated by the chat or the
 * remembering switch: nothing here calls the model, and a member can always see and delete what is stored. A fact
 * that is not the caller's answers exactly like one that does not exist.
 */
@RestController("chatMemoryController")
@RequestMapping("/api/v1/chat/memory")
class MemoryController {

    private final MemoryFactStore facts;
    private final ChatCaller caller;
    private final ChatMemorySwitch memorySwitch;

    MemoryController(MemoryFactStore facts, ChatCaller caller, ChatMemorySwitch memorySwitch) {
        this.facts = facts;
        this.caller = caller;
        this.memorySwitch = memorySwitch;
    }

    @Schema(name = "ChatMemoryFact")
    record FactView(UUID id, String label, String value, Instant updatedAt) {

        static FactView of(Fact fact) {
            return new FactView(fact.id(), fact.label(), fact.value(), fact.updatedAt());
        }
    }

    @Schema(name = "ChatMemoryList")
    record FactList(List<FactView> items,
            @Schema(description = "Whether the assistant is learning new facts; the list shows and deletes either way")
            boolean enabled) {
    }

    @Operation(operationId = "listChatMemory")
    @ApiResponse(responseCode = "200")
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    FactList list(@AuthenticationPrincipal Jwt jwt) {
        UUID owner = caller.require(jwt).id();
        return new FactList(facts.all(owner).stream().map(FactView::of).toList(), memorySwitch.enabled());
    }

    @Operation(operationId = "deleteChatMemoryFact", description = "Also stops the member's conversations from "
            + "teaching the assistant anything they said before now.")
    @ApiResponse(responseCode = "204")
    @ApiResponse(responseCode = "404", description = "chat-memory-fact-not-found; missing or not the member's",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteOne(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        if (!facts.deleteOne(caller.require(jwt).id(), id)) {
            throw ChatProblemException.memoryFactNotFound();
        }
    }

    @Operation(operationId = "deleteAllChatMemory", description = "Answers 204 also when nothing was stored. Also "
            + "stops the member's conversations from teaching the assistant anything they said before now.")
    @ApiResponse(responseCode = "204")
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteAll(@AuthenticationPrincipal Jwt jwt) {
        facts.deleteAll(caller.require(jwt).id());
    }
}
