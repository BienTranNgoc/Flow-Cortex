/**
 * The functions the chat model may call, and the rules for who may call which.
 * <p>
 * To add a tool: (1) add its {@link com.flowcortex.chat.tools.ToolDescriptor} to {@code ChatToolsConfig.builtIn()}
 * with its name, schema and a {@link com.flowcortex.chat.tools.ToolRisk} (READ, WRITE or SPEND; a SPEND tool the
 * model may call must need approval); (2) name it in the {@link com.flowcortex.chat.tools.SurfaceProfile} of every
 * surface that may offer it, in the order the model should see it; (3) add its case to
 * {@link com.flowcortex.chat.tools.ChatTools#call}. A tool that no profile names is never offered, and a call to
 * it is refused by {@link com.flowcortex.chat.tools.ToolDecider}, which also checks the arguments against the
 * schema and says whether the call runs, pauses for the member's approval, or goes back to the model. A wrong registry or profile stops the application
 * at startup.
 */
package com.flowcortex.chat.tools;
