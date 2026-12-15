package com.flowcortex.chat.tools;

/** What a tool may do: READ changes nothing, WRITE changes data the member owns for no credit, SPEND costs credit. */
public enum ToolRisk {
    READ,
    WRITE,
    SPEND
}
