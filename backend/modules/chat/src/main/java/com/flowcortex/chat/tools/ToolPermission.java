package com.flowcortex.chat.tools;

/** Who may call a tool: MODEL tools can be offered to the model; SERVER_ONLY tools are for the server's own code. */
public enum ToolPermission {
    MODEL,
    SERVER_ONLY
}
