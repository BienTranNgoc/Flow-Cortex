package com.flowcortex.llm.api;

import java.util.List;

/** Evaluates already validated images against a server-defined profile. Findings are advisory. */
public interface ImageInspection {
    String CAPABILITY = "image.inspect";

    enum Profile { AD_VIDEO }

    enum Code { PRODUCT_MISMATCH, PRODUCT_UNCLEAR, MC_FACE_UNCLEAR, MC_MULTIPLE_FACES, MC_MOUTH_OBSCURED,
        BACKGROUND_CONFLICT }

    enum Status { CLEAR, WARNING, UNAVAILABLE, SKIPPED }

    record Request(Profile profile, String product, String description, String sceneNote, List<LlmImage> images) {
        public Request {
            images = List.copyOf(images);
        }
    }

    record Finding(String target, Code code) { }

    /** Findings from successful batches are retained when another batch is unavailable. */
    record Result(Status status, List<Finding> findings) { }

    Result inspect(Request request);
}
