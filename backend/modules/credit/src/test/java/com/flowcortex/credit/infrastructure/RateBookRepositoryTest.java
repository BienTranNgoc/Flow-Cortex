package com.flowcortex.credit.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.PricingUnit;
import com.flowcortex.credit.api.TextCall;
import com.flowcortex.credit.api.TextModel;
import com.flowcortex.credit.domain.CapabilityPricing;
import com.flowcortex.credit.domain.RateCard;
import com.flowcortex.credit.infrastructure.RateBookRepository.PricingRows;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class RateBookRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-10-18T09:00:00Z");
    private static final OffsetDateTime FROM = NOW.atOffset(ZoneOffset.UTC);
    private static final OffsetDateTime TO = NOW.plusSeconds(3600).atOffset(ZoneOffset.UTC);

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final RateBookRepository repository = new RateBookRepository(jdbc);

    @Test
    void emptyInputsReturnEmptyWithoutQuerying() {
        assertThat(repository.findPricing(List.of())).isEqualTo(new PricingRows(Map.of(), Map.of()));
        assertThat(repository.findCards(List.of())).isEmpty();
        assertThat(repository.findTextCards(List.of())).isEmpty();
        verifyNoInteractions(jdbc);
    }

    @Test
    void findPricingMapsCapabilitiesCardsDimensionsAndNulls() throws SQLException {
        UUID cardId1 = UUID.randomUUID();
        UUID cardId2 = UUID.randomUUID();
        Array paramsArray = mock(Array.class);
        when(paramsArray.getArray()).thenReturn(new String[] {"numImages"});

        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("capability")).thenReturn("image.gen", "image.gen", "echo");
        when(rs.getString("estimator_kind")).thenReturn("rate_card", "free");
        when(rs.getString("pricing_unit")).thenReturn("per_image", (String) null);
        when(rs.getArray("quantity_params")).thenReturn(paramsArray, (Array) null);
        when(rs.getString("rate_card_ref")).thenReturn("image.gen", (String) null);
        when(rs.getString("provider_key")).thenReturn("fal", (String) null);

        when(rs.getObject("card_id")).thenReturn(cardId1, cardId2, null);
        when(rs.getObject("card_id", UUID.class)).thenReturn(cardId1, cardId2);
        when(rs.getString("card_ref")).thenReturn("image.gen", "image.gen");
        when(rs.getString("card_unit")).thenReturn("per_image", "per_image");
        when(rs.getString("card_provider")).thenReturn("fal", "fal");
        when(rs.getString("card_model")).thenReturn("flux", (String) null);
        when(rs.getString("card_dimensions")).thenReturn("{\"resolution\":\"1080p\"}", (String) null);
        when(rs.getBigDecimal("card_price")).thenReturn(BigDecimal.TEN, BigDecimal.ONE);
        when(rs.getBigDecimal("card_markup")).thenReturn(BigDecimal.ZERO, BigDecimal.ZERO);
        when(rs.getObject("card_from", OffsetDateTime.class)).thenReturn(FROM, FROM);
        when(rs.getObject("card_to", OffsetDateTime.class)).thenReturn(TO, (OffsetDateTime) null);

        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            handler.processRow(rs);
            handler.processRow(rs);
            handler.processRow(rs);
            return null;
        }).when(jdbc).query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));

        PricingRows rows = repository.findPricing(List.of("image.gen", "echo"));

        assertThat(rows.mappings()).containsOnlyKeys("image.gen", "echo");
        assertThat(rows.mappings().get("image.gen").kind()).isEqualTo(CapabilityPricing.Kind.RATE_CARD);
        assertThat(rows.mappings().get("image.gen").quantityParams()).containsExactly("numImages");
        assertThat(rows.mappings().get("echo").kind()).isEqualTo(CapabilityPricing.Kind.FREE);
        assertThat(rows.mappings().get("echo").unit()).isNull();
        assertThat(rows.cardsByRef().get("image.gen")).hasSize(2);
        assertThat(rows.cardsByRef().get("image.gen").get(0).dimensions()).containsEntry("resolution", "1080p");
        assertThat(rows.cardsByRef().get("image.gen").get(0).effectiveTo()).isEqualTo(TO.toInstant());
        assertThat(rows.cardsByRef().get("image.gen").get(1).dimensions()).isNull();
        assertThat(rows.cardsByRef().get("image.gen").get(1).effectiveTo()).isNull();
    }

    @Test
    void findPricingRejectsUnknownEstimatorKindAndPricingUnit() throws SQLException {
        ResultSet badKind = mock(ResultSet.class);
        when(badKind.getString("capability")).thenReturn("x");
        when(badKind.getString("estimator_kind")).thenReturn("bogus");
        doAnswer(inv -> {
            ((RowCallbackHandler) inv.getArgument(2)).processRow(badKind);
            return null;
        }).when(jdbc).query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));

        assertThatThrownBy(() -> repository.findPricing(List.of("x")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("estimator_kind");

        ResultSet badUnit = mock(ResultSet.class);
        when(badUnit.getString("capability")).thenReturn("x");
        when(badUnit.getString("estimator_kind")).thenReturn("rate_card");
        when(badUnit.getString("pricing_unit")).thenReturn("bad_unit");
        doAnswer(inv -> {
            ((RowCallbackHandler) inv.getArgument(2)).processRow(badUnit);
            return null;
        }).when(jdbc).query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));

        assertThatThrownBy(() -> repository.findPricing(List.of("x")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pricing_unit");
    }

    @Test
    @SuppressWarnings("unchecked")
    void findCardsFindTextCardsLockCloseAndInsertMapRows() throws SQLException {
        UUID id = UUID.randomUUID();
        ResultSet rs = mockCardResultSet(id, TextCall.REF, "per_1m_tokens_in", "gemini", "flash");

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<RateCard> mapper = inv.getArgument(2);
            return List.of(mapper.mapRow(rs, 0));
        });
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<RateCard> mapper = inv.getArgument(2);
            return mapper.mapRow(rs, 0);
        });

        Map<String, List<RateCard>> byRef = repository.findCards(List.of(TextCall.REF));
        assertThat(byRef.get(TextCall.REF)).hasSize(1);

        TextModel model = new TextModel("gemini", "flash");
        assertThat(repository.findTextCards(List.of(model))).hasSize(1);
        assertThat(repository.lockLiveTextRows(model, PricingUnit.PER_1M_TOKENS_IN, NOW)).hasSize(1);
        assertThat(repository.closeRow(id, NOW)).isEqualTo(1);
        RateCard inserted = repository.insertTextRow(
                model, PricingUnit.PER_1M_TOKENS_IN, BigDecimal.TEN, BigDecimal.ZERO, NOW);
        assertThat(inserted.id()).isEqualTo(id);
        assertThat(inserted.model()).isEqualTo("flash");
    }

    private static ResultSet mockCardResultSet(UUID id, String ref, String unit, String provider, String model)
            throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("card_id", UUID.class)).thenReturn(id);
        when(rs.getString("card_ref")).thenReturn(ref);
        when(rs.getString("card_unit")).thenReturn(unit);
        when(rs.getString("card_provider")).thenReturn(provider);
        when(rs.getString("card_model")).thenReturn(model);
        when(rs.getString("card_dimensions")).thenReturn(null);
        when(rs.getBigDecimal("card_price")).thenReturn(BigDecimal.TEN);
        when(rs.getBigDecimal("card_markup")).thenReturn(BigDecimal.ZERO);
        when(rs.getObject("card_from", OffsetDateTime.class)).thenReturn(FROM);
        when(rs.getObject("card_to", OffsetDateTime.class)).thenReturn(null);
        return rs;
    }
}
