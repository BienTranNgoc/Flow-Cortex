/**
 * LLM module: calls to a hosted language model, behind one provider-neutral port.
 * <p>
 * This is a Spring Modulith application module. Other modules reach it only through its public
 * {@code api} port; it depends only on the shared web and security interfaces, the credit module's
 * {@code api} package (text prices) and the jobs module's {@code api} port.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "LLM",
        allowedDependencies = {"shared :: web", "shared :: security", "credit :: api", "jobs :: api"}
)
package com.flowcortex.llm;
