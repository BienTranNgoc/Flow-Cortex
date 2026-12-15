package com.flowcortex.workflow.infrastructure;

import com.flowcortex.workflow.domain.AdVideoInput;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AdVideoInputRepository extends JpaRepository<AdVideoInput, UUID> {
}
