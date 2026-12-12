/**
 * Public API of the LLM module: the {@link com.flowcortex.llm.api.LlmClient} port for one named model
 * and the {@link com.flowcortex.llm.api.LlmSlots} port for configured model chains, with their request
 * ({@link com.flowcortex.llm.api.LlmSlotRequest} for a slot's JSON call) and result types;
 * {@link com.flowcortex.llm.api.ModelDescriptors} serves the code-defined model fact
 * sheets and {@link com.flowcortex.llm.api.CapabilityDeclarations} takes the capabilities a module runs;
 * {@link com.flowcortex.llm.api.ModelCatalog} resolves a capability to its model row and reads its on/off
 * state from the in-memory catalog snapshot;
 * a slot call may carry an {@link com.flowcortex.llm.api.LlmVideo} and
 * {@link com.flowcortex.llm.api.LlmCooldowns} lists the models cooling after repeated faults;
 * {@link com.flowcortex.llm.api.CapabilityModels} lists the models each capability can run.
 */
@org.springframework.modulith.NamedInterface("api")
package com.flowcortex.llm.api;
