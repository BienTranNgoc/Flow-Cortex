package com.flowcortex.chat.web;

import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.chat.config.ChatMemorySwitch;
import com.flowcortex.chat.memory.FactEdit;
import com.flowcortex.chat.memory.FactVersions.Version;
import com.flowcortex.chat.memory.MemoryFactStore;
import com.flowcortex.chat.memory.MemoryFactStore.Fact;
import com.flowcortex.shared.web.LocalizedMessage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code /api/v1/chat/memory} — what Nodi remembers about the signed-in member. Not gated by the chat or the
 * remembering switch: nothing here calls the model, and a member can always see and change what is stored. A fact
 * that is not the caller's answers exactly like one that does not exist.
 */
@RestController("chatMemoryController")
@RequestMapping("/api/v1/chat/memory")
class MemoryController {

    private final MemoryFactStore facts;
    private final ChatCaller caller;
    private final ChatMemorySwitch memorySwitch;
    private final ChatMemoryProperties properties;

    private final JsonMapper json;
    private final Clock clock;

    MemoryController(MemoryFactStore facts, ChatCaller caller, ChatMemorySwitch memorySwitch,
            ChatMemoryProperties properties, JsonMapper json, Clock clock) {
        this.facts = facts;
        this.caller = caller;
        this.memorySwitch = memorySwitch;
        this.properties = properties;
        this.json = json;
        this.clock = clock;
    }

    @Schema(name = "ChatMemoryFact")
    record FactView(UUID id,
            @Schema(allowableValues = {"brand", "audience", "style", "content", "work", "other"}) String topic,
            String label, String value,
            @Schema(allowableValues = {"learned", "member"},
                    description = "Who wrote the current text: the assistant or the member") String source,
            Instant updatedAt) {

        static FactView of(Fact fact) {
            return new FactView(fact.id(), fact.topic().wire(), fact.label(), fact.value(), fact.source(),
                    fact.updatedAt());
        }
    }

    @Schema(name = "ChatMemoryList")
    record FactList(List<FactView> items,
            @Schema(description = "Whether remembering is on for this service; the list shows and changes either way")
            boolean enabled,
            @Schema(description = "The member's own switch: off stops both learning and using the facts")
            boolean memberEnabled,
            @Schema(description = "While remembering is on, an answer uses this many facts: the first ones of the list")
            int factsPerTurn) {
    }

    @Schema(name = "ChatMemoryFactEdit")
    record FactEditBody(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    allowableValues = {"brand", "audience", "style", "content", "work", "other"}) String topic,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "1-80 characters") String label,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "1-300 characters") String value) {
    }

    @Schema(name = "ChatMemoryFactVersion")
    record VersionView(int version,
            @Schema(allowableValues = {"brand", "audience", "style", "content", "work", "other"}) String topic,
            String label, String value, @Schema(allowableValues = {"learned", "member"}) String source,
            Instant writtenAt, Instant replacedAt) {

        static VersionView of(Version version) {
            return new VersionView(version.version(), version.topic().wire(), version.label(), version.value(),
                    version.source(), version.writtenAt(), version.replacedAt());
        }
    }

    @Schema(name = "ChatMemorySettings")
    record SettingsBody(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Boolean enabled) {
    }

    @Schema(name = "ChatMemoryExportFact")
    record ExportedFact(String topic, String label, String value, String source, Instant updatedAt,
            List<VersionView> earlierVersions) {
    }

    @Schema(name = "ChatMemoryExport")
    record Export(Instant exportedAt, List<ExportedFact> facts) {
    }

    @Operation(operationId = "listChatMemory")
    @ApiResponse(responseCode = "200")
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    FactList list(@AuthenticationPrincipal Jwt jwt) {
        UUID owner = caller.require(jwt).id();
        return new FactList(facts.all(owner).stream().map(FactView::of).toList(), memorySwitch.enabled(),
                !facts.optedOut(owner), properties.factsPerTurn());
    }

    @Operation(operationId = "saveChatMemorySettings", description = "Off keeps every fact but neither learns new ones "
            + "nor uses them in answers. What was said before a change is never learned after it.")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "400", description = "validation-failed (errors.enabled)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @PutMapping(value = "/settings", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    SettingsBody saveSettings(@AuthenticationPrincipal Jwt jwt, @RequestBody SettingsBody body) {
        UUID owner = caller.require(jwt).id();
        if (body.enabled() == null) {
            throw ChatProblemException.validationFailed(
                    Map.of("enabled", new LocalizedMessage("chat.memory.enabled.invalid")));
        }
        facts.setRemembering(owner, body.enabled());
        return body;
    }

    @Operation(operationId = "exportChatMemory", description = "Every fact with its earlier versions as a JSON file")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = Export.class)))
    @GetMapping(value = "/export", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<byte[]> export(@AuthenticationPrincipal Jwt jwt) {
        UUID owner = caller.require(jwt).id();
        Map<UUID, List<Version>> versions = facts.versionsByFact(owner);
        Instant now = clock.instant();
        Export export = new Export(now, facts.all(owner).stream().map(fact -> new ExportedFact(fact.topic().wire(),
                fact.label(), fact.value(), fact.source(), fact.updatedAt(),
                versions.getOrDefault(fact.id(), List.of()).stream().map(VersionView::of).toList())).toList());
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("nodi-memory-" + LocalDate.ofInstant(now, ZoneOffset.UTC) + ".json").build()
                        .toString())
                .body(json.writerWithDefaultPrettyPrinter().writeValueAsBytes(export));
    }

    @Operation(operationId = "editChatMemoryFact", description = "The text it replaces is kept as an earlier version")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "400", description = "validation-failed (errors.topic, errors.label, errors.value)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "chat-memory-fact-not-found; missing or not the member's",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    FactView edit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody FactEditBody body) {
        UUID owner = caller.require(jwt).id();
        return facts.edit(owner, id, FactEdit.of(body.topic(), body.label(), body.value())).map(FactView::of)
                .orElseThrow(ChatProblemException::memoryFactNotFound);
    }

    @Operation(operationId = "listChatMemoryFactVersions", description = "What the fact said before each change, "
            + "newest first; the latest 20")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "404", description = "chat-memory-fact-not-found; missing or not the member's",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping(value = "/{id}/versions", produces = MediaType.APPLICATION_JSON_VALUE)
    List<VersionView> versions(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return facts.versions(caller.require(jwt).id(), id).orElseThrow(ChatProblemException::memoryFactNotFound)
                .stream().map(VersionView::of).toList();
    }

    @Operation(operationId = "restoreChatMemoryFactVersion", description = "Brings the earlier text back; the text it "
            + "replaces becomes a version itself")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "404", description = "chat-memory-version-not-found; missing or not the member's",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping(value = "/{id}/versions/{version}/restore", produces = MediaType.APPLICATION_JSON_VALUE)
    FactView restore(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable int version) {
        return facts.restore(caller.require(jwt).id(), id, version).map(FactView::of)
                .orElseThrow(ChatProblemException::memoryVersionNotFound);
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
