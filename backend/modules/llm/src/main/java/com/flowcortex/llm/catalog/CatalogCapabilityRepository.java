package com.flowcortex.llm.catalog;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface CatalogCapabilityRepository extends JpaRepository<CatalogCapability, String> {

    List<CatalogCapability> findAllByOrderByCategoryAscCapabilityAsc();

    /** Every capability's key and switch, for the in-memory snapshot. */
    List<CapabilityFlag> findAllBy();

    /** One capability's key and whether it is on. */
    interface CapabilityFlag {

        String getCapability();

        Boolean getEnabled();
    }
}
