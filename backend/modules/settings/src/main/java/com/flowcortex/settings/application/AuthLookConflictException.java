package com.flowcortex.settings.application;

import com.flowcortex.settings.infrastructure.AuthLookStore.Period;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import java.time.Instant;

/** A schedule change refused by the schedule's state; carries the period that stands in the way, when known. */
public class AuthLookConflictException extends ConflictException {

    static final String OVERLAP = "auth_look_overlap";
    static final String STALE = "auth_look_stale";
    static final String NOT_EDITABLE = "auth_look_not_editable";

    private final transient Period period;
    private final Instant at;

    public AuthLookConflictException(String code, String messageKey, Period period, Instant at) {
        super(new LocalizedMessage(messageKey), code);
        this.period = period;
        this.at = at;
    }

    /** Null when the database refused an overlap the service had not seen. */
    public Period period() {
        return period;
    }

    /** The instant the change was judged at. */
    public Instant at() {
        return at;
    }
}
