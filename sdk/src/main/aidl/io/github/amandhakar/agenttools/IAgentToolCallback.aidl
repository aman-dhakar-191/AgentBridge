package io.github.amandhakar.agenttools;

/** Receives one JSON-RPC response (an empty string for a notification). */
oneway interface IAgentToolCallback {
    void onResponse(String response);
}
