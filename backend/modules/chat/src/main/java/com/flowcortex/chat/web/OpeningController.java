package com.flowcortex.chat.web;

import com.flowcortex.chat.personal.MemberContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/chat/opening} — where the signed-in member stands, so the empty new thread can greet them. Not
 * gated by the chat switch: nothing here calls the model. The stage is read fresh, since there is no conversation
 * yet to settle it on.
 */
@RestController("chatOpeningController")
@RequestMapping("/api/v1/chat/opening")
class OpeningController {

    private final MemberContext members;
    private final ChatCaller caller;

    OpeningController(MemberContext members, ChatCaller caller) {
        this.members = members;
        this.caller = caller;
    }

    @Schema(name = "ChatOpening")
    record Opening(@Schema(allowableValues = {"new", "activating", "returning", "neutral"},
            description = "neutral when the stage could not be read") String stage) {
    }

    @Operation(operationId = "getChatOpening")
    @ApiResponse(responseCode = "200")
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    Opening opening(@AuthenticationPrincipal Jwt jwt) {
        return new Opening(members.stage(caller.require(jwt).id()).wire());
    }
}
