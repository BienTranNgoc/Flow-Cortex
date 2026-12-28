package com.flowcortex.workflow.application;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.workflow.api.ComposedVideoWorkflow;
import com.flowcortex.workflow.api.FilmWorkflow;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * The seeded workflows whose runs the server makes: nobody sees or edits them, their steps are compiled per run, a
 * step picks its bound inputs by name and a voice may be longer than an ad video.
 */
final class SystemWorkflows {

    private SystemWorkflows() {
    }

    static boolean isSystemMade(UUID workflowId) {
        return FilmWorkflow.ID.equals(workflowId) || ComposedVideoWorkflow.ID.equals(workflowId);
    }

    /**
     * A film reads its runs and pays for them, so its member changes none: a step made again would be charged and
     * never used, and a stopped, edited or deleted run is not what the film started.
     */
    static void refuseFilmRunChange(UUID workflowId) {
        if (FilmWorkflow.ID.equals(workflowId)) {
            throw new LocalizedStatusException(HttpStatus.BAD_REQUEST,
                    new LocalizedMessage("workflow.run.retry.film"));
        }
    }
}
