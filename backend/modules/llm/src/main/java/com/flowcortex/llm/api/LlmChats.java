package com.flowcortex.llm.api;

/** Opens chat turns on the chain of models an admin chose for the chat. */
public interface LlmChats {

    /** A turn that has asked nothing yet; the chain is read at its first round and kept until the turn ends. */
    LlmChatTurn open();
}
