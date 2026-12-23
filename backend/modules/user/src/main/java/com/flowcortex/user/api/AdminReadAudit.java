package com.flowcortex.user.api;

import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Records an admin's read of member data in the audit log before the data leaves. */
public interface AdminReadAudit {

    /**
     * Writes one successful {@code action} row. Call it before the data is loaded or returned: when the row cannot
     * be written it throws, so nothing is released unrecorded.
     *
     * @param action {@code <resource_type>.<verb>}; an action new here also goes into the audit viewer's list
     * @param label a name for the resource that is safe to show to every audit reader, or null
     * @param summary what else to record, or null; never the data that is read
     * @throws com.flowcortex.shared.web.LocalizedStatusException 503 when the row could not be written
     */
    void recordOrRefuse(UUID actorId, String action, String resourceType, String resourceId, String label,
            JsonNode summary, String clientAddress, String userAgent);
}
