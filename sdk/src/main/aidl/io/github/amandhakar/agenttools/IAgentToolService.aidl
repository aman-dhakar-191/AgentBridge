package io.github.amandhakar.agenttools;

import io.github.amandhakar.agenttools.IAgentToolCallback;

/**
 * The whole transport: one MCP JSON-RPC message in, one out. Methods: initialize, ping, tools/list, tools/call.
 * oneway, so a slow tool (or one waiting for the user's tap) never blocks the caller's binder thread.
 */
oneway interface IAgentToolService {
    void handle(String request, IAgentToolCallback callback);
}
