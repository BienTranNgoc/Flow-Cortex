package com.flowcortex.llm.catalog;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface CatalogModelRepository extends JpaRepository<CatalogModel, CatalogModel.Key> {

    Page<CatalogModel> findByCapabilityOrderByModelKeyAsc(String capability, Pageable pageable);

    /** The rows of every named capability in one statement, ordered by capability then model key. */
    @Query("SELECT m FROM CatalogModel m WHERE m.capability IN :capabilities ORDER BY m.capability, m.modelKey")
    List<CatalogModel> findByCapabilityIn(@Param("capabilities") Collection<String> capabilities);

    /** Every model row's resolver fields, for the in-memory snapshot. */
    List<ModelFields> findAllByOrderByCapabilityAscModelKeyAsc();

    /** One capability's resolver fields, ordered by model key. */
    List<ModelFields> findFieldsByCapabilityOrderByModelKeyAsc(String capability);

    /** The columns of a model row the resolver reads. */
    interface ModelFields {

        String getCapability();

        String getModelKey();

        String getProviderKey();

        String getMode();

        Boolean getEnabled();

        Boolean getNotImplemented();

        String getTier();
    }

    /**
     * Creates the row only if no row holds the (capability, model key) pair: {@code 1} when created, {@code 0}
     * when the pair is taken. One statement, so two concurrent creates give one winner and never overwrite
     * its row.
     */
    @Modifying
    @Query(value = "INSERT INTO model_catalog (capability, model_key, provider_key, vendor_label, maker_label, "
            + "mode, enabled, not_implemented, tier, created_at, updated_at) "
            + "VALUES (:capability, :modelKey, :providerKey, :vendorLabel, :makerLabel, :mode, :enabled, "
            + ":notImplemented, :tier, :now, :now) "
            + "ON CONFLICT (capability, model_key) DO NOTHING", nativeQuery = true)
    int insertIfAbsent(@Param("capability") String capability, @Param("modelKey") String modelKey,
            @Param("providerKey") String providerKey, @Param("vendorLabel") String vendorLabel,
            @Param("makerLabel") String makerLabel, @Param("mode") String mode,
            @Param("enabled") boolean enabled, @Param("notImplemented") boolean notImplemented,
            @Param("tier") String tier, @Param("now") Instant now);
}
