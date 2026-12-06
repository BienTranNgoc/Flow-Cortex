package com.flowcortex.chat.tools;

import com.flowcortex.llm.api.LlmTool;

/**
 * One chat tool as the model sees it, plus how risky it is.
 *
 * @param description the text offered to the model beside the schema
 * @param schemaJson the provider's parameter schema, as JSON text
 * @param needsApproval a person must confirm before the effect happens
 * @param modelCallable the model may call it; a SPEND tool the model may call must need approval
 */
public record ToolDescriptor(String name, String description, String schemaJson, ToolRisk risk,
        boolean needsApproval, boolean modelCallable) {

    public ToolDescriptor {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("a chat tool needs a name");
        }
        if (risk == null) {
            throw new IllegalArgumentException("chat tool '" + name + "' has no risk class");
        }
        if (schemaJson == null || schemaJson.isBlank()) {
            throw new IllegalArgumentException("chat tool '" + name + "' has no schema");
        }
        if (risk == ToolRisk.SPEND && modelCallable && !needsApproval) {
            throw new IllegalArgumentException("chat tool '" + name
                    + "' spends credit and the model may call it, so it must need approval");
        }
    }

    /** The declaration sent to the model. */
    LlmTool declaration() {
        return new LlmTool(name, description, schemaJson);
    }
}
