package com.flowcortex.workflow.application.provider;

/** The llm slots dubbing calls; each must be configured under {@code flowcortex.llm.gemini.slots}. */
public final class DubSlots {

    public static final String TRANSLATE = "dub-translate";
    public static final String SPEECH = "dub-speech";
    /** The simulated viewers of a review: a member waits for it, so its config gives each model one try. */
    public static final String AUDIENCE = "dub-audience";

    private DubSlots() {
    }
}
