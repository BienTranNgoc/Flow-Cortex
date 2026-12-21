package com.flowcortex.billing.terms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.terms.AcceptedTermsReader.AcceptedTerms;
import com.flowcortex.billing.terms.AcceptedTermsReader.Provenance;
import com.flowcortex.billing.terms.AcceptedTermsReader.PurchaseRef;
import com.flowcortex.content.api.PublicationIndex;
import com.flowcortex.content.api.PublicationIndex.PublicationRef;
import com.flowcortex.content.api.PublicationIndex.PublicationText;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class AcceptedTermsReaderTest {

    private static final Instant T1 = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant T2 = Instant.parse("2026-06-01T00:00:00Z");
    private static final UUID REV1 = UUID.randomUUID();
    private static final UUID TX1 = UUID.randomUUID();
    private static final UUID TX2 = UUID.randomUUID();

    private final PublicationIndex publications = mock(PublicationIndex.class);
    private final AcceptedTermsReader reader = new AcceptedTermsReader(publications);
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void currentPublicationIdAndProvenanceOfCoverEmptyMatchedAndFallback() throws Exception {
        PublicationRef ref = new PublicationRef(REV1, T2);
        when(publications.publications(AcceptedTermsReader.SLUG)).thenReturn(List.of(ref));
        assertThat(reader.currentPublicationId()).contains(REV1);

        assertThat(reader.provenanceOf(List.of())).isEmpty();

        PublicationText live = new PublicationText(REV1, T2, "1", mapper.readTree("[]"), mapper.readTree("{}"));
        when(publications.live(AcceptedTermsReader.SLUG)).thenReturn(Optional.of(live));

        Map<UUID, Provenance> res = reader.provenanceOf(List.of(
                new PurchaseRef(TX1, REV1, T2),
                new PurchaseRef(TX2, null, T1)));
        assertThat(res.get(TX1).revisionId()).isEqualTo(REV1);
        assertThat(res.get(TX1).source()).isEqualTo(AgreementTerms.RECORDED);
        assertThat(res.get(TX2).revisionId()).isNull();
        assertThat(res.get(TX2).source()).isEqualTo(AgreementTerms.NO_RECORD);

        Map<UUID, Provenance> allMatched = reader.provenanceOf(List.of(new PurchaseRef(TX1, REV1, T2)));
        assertThat(allMatched).containsOnlyKeys(TX1);

        when(publications.live(AcceptedTermsReader.SLUG)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.provenanceOf(List.of(new PurchaseRef(TX2, null, T1))))
                .isInstanceOf(TermsUnavailableException.class);
    }

    @Test
    void resolveHandlesChosenLiveAndUnavailable() throws Exception {
        PublicationRef ref = new PublicationRef(REV1, T2);
        PublicationText text = new PublicationText(REV1, T2, "1", mapper.readTree("[{\"h\":\"t\"}]"),
                mapper.readTree("{}"));
        when(publications.publications(AcceptedTermsReader.SLUG)).thenReturn(List.of(ref));
        when(publications.publication(AcceptedTermsReader.SLUG, REV1)).thenReturn(Optional.of(text));

        AcceptedTerms pinned = reader.resolve(REV1, T2);
        assertThat(pinned.provenance().revisionId()).isEqualTo(REV1);
        assertThat(pinned.sections()).isNotNull();

        when(publications.publication(AcceptedTermsReader.SLUG, REV1)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.resolve(REV1, T2))
                .isInstanceOf(TermsUnavailableException.class);

        when(publications.live(AcceptedTermsReader.SLUG)).thenReturn(Optional.of(text));
        AcceptedTerms fallback = reader.resolve(null, T1);
        assertThat(fallback.provenance().source()).isEqualTo(AgreementTerms.NO_RECORD);

        when(publications.live(AcceptedTermsReader.SLUG)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.resolve(null, T1))
                .isInstanceOf(TermsUnavailableException.class)
                .satisfies(e -> assertThat(((TermsUnavailableException) e).getDetail()).isNotNull());
    }
}
