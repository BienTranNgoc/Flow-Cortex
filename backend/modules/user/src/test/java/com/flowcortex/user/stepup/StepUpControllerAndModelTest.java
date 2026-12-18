package com.flowcortex.user.stepup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.api.StepUpPurpose;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;

class StepUpControllerAndModelTest {

    private static final Instant NOW = Instant.parse("2026-10-29T00:00:00Z");

    @Test
    void stepUpControllerMintsAndCapsUserAgent() {
        StepUpService service = mock(StepUpService.class);
        StepUpController controller = new StepUpController(service);
        UUID userId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("tok").header("alg", "none").subject(userId.toString()).build();

        String longUa = "x".repeat(600);
        when(service.mint(userId, "secret", StepUpPurpose.PAT_CREATE, "127.0.0.1", "x".repeat(512)))
                .thenReturn(new StepUpService.MintedProof("proof-1", NOW));

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("127.0.0.1");
        req.addHeader(HttpHeaders.USER_AGENT, longUa);

        ResponseEntity<StepUpController.StepUpResponse> res = controller.stepUp(jwt,
                new StepUpController.StepUpRequest("secret", "PAT_CREATE"), req);

        assertThat(res.getBody()).isNotNull();
        assertThat(res.getBody().stepUpProof()).isEqualTo("proof-1");
        assertThat(res.getBody().expiresAt()).isEqualTo(NOW);

        when(service.mint(userId, "secret", StepUpPurpose.PAT_CREATE, "127.0.0.1", null))
                .thenReturn(new StepUpService.MintedProof("proof-2", NOW));
        MockHttpServletRequest noUaReq = new MockHttpServletRequest();
        noUaReq.setRemoteAddr("127.0.0.1");
        controller.stepUp(jwt, new StepUpController.StepUpRequest("secret", "PAT_CREATE"), noUaReq);

        when(service.mint(userId, "secret", StepUpPurpose.PAT_CREATE, "127.0.0.1", "short"))
                .thenReturn(new StepUpService.MintedProof("proof-3", NOW));
        MockHttpServletRequest shortUaReq = new MockHttpServletRequest();
        shortUaReq.setRemoteAddr("127.0.0.1");
        shortUaReq.addHeader(HttpHeaders.USER_AGENT, "short");
        controller.stepUp(jwt, new StepUpController.StepUpRequest("secret", "PAT_CREATE"), shortUaReq);
        verify(service).mint(userId, "secret", StepUpPurpose.PAT_CREATE, "127.0.0.1", "short");
    }

    @Test
    void knownStepUpPurposeValidatorChecksNullValidAndUnknown() {
        KnownStepUpPurposeValidator validator = new KnownStepUpPurposeValidator();
        assertThat(validator.isValid(null, null)).isTrue();
        assertThat(validator.isValid("PAT_CREATE", null)).isTrue();
        assertThat(validator.isValid("UNKNOWN_PURPOSE", null)).isFalse();
    }

    @Test
    void stepUpProofAccessorsAndDefaultConsume() {
        UUID id = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        StepUpProof proof = new StepUpProof(id, userId, "PAT_CREATE", "hash", NOW, NOW.plusSeconds(60));
        assertThat(proof.getId()).isEqualTo(id);
        assertThat(proof.getCreatedAt()).isEqualTo(NOW);
        assertThat(proof.getConsumedAt()).isNull();
        assertThat(new StepUpProof().getId()).isNull();

        StepUpProofRepository repo = mock(StepUpProofRepository.class);
        StepUpProofRepository.SpentRow row = mock(StepUpProofRepository.SpentRow.class);
        when(row.getUserId()).thenReturn(userId);
        when(row.getPurpose()).thenReturn("PAT_CREATE");
        when(row.getExpiresAt()).thenReturn(NOW.plusSeconds(60));
        when(repo.spend("hash", NOW)).thenReturn(Optional.of(row));
        when(repo.consume("hash", NOW)).thenCallRealMethod();

        Optional<ConsumedProof> consumed = repo.consume("hash", NOW);
        assertThat(consumed).isPresent();
        assertThat(consumed.get().userId()).isEqualTo(userId);
        assertThat(consumed.get().purpose()).isEqualTo("PAT_CREATE");
    }
}
