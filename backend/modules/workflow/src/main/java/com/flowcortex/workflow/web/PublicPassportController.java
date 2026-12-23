package com.flowcortex.workflow.web;

import com.flowcortex.workflow.application.VideoPassports;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/v1/passports/{code}} for anyone holding the link: 404 for an unknown or malformed code, 410
 * while the owner has it switched off. Never cached, so switching off or hiding lines takes effect at once.
 */
@RestController
class PublicPassportController {

    private final VideoPassports passports;

    PublicPassportController(VideoPassports passports) {
        this.passports = passports;
    }

    @SecurityRequirements
    @GetMapping(value = "/api/v1/passports/{code}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PublicPassportResponse> getPublicPassport(@PathVariable String code) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(PublicPassportResponse.from(passports.open(code)));
    }
}
