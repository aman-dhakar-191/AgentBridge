# Agent Bridge

Lets AI agents use apps on your Android phone, with you deciding which app may be used and confirming anything
that acts.

- **Agent Tools SDK** (`sdk/`): an Android library. An app lists its tools (name, description, JSON schema) and
  serves them through an exported service using MCP's own messages. Agent apps find every such app with one
  PackageManager query.
- **Agent Bridge** (`bridge/`): an app that finds those apps, has a **test console** to call any tool by hand, and
  turns them into **one MCP connector for Claude** through a free Cloudflare tunnel.

See [docs/DESIGN.md](docs/DESIGN.md) for the protocol, the permission model and why this doesn't build on Android
AppFunctions yet.

## Try it

1. Install Agent Bridge and an app that uses the SDK (Contacts is the first).
2. Open Agent Bridge. On **Apps**, Contacts asks in a notification whether Agent Bridge may use it. Tap Allow.
3. On **Console**, pick `contacts__search_contacts`, type a name, tap Run.
4. On **Connector**, turn it on, copy the URL, and in Claude go to Settings, then Connectors, then
   Add custom connector, and paste it. Then ask Claude "find my contact Ravi".

## Use the SDK in your app

```kotlin
// settings.gradle.kts, dependencyResolutionManagement.repositories:
// the SDK is attached to each AgentBridge release as agent-tools-sdk-<version>.aar
ivy("https://github.com/aman-dhakar-191/AgentBridge/releases/download/") {
    patternLayout { artifact("v[revision]/[artifact]-[revision].[ext]") }
    metadataSources { artifact() }
    content { includeGroup("aman-dhakar-191") }
}
// app/build.gradle.kts (the SDK also needs kotlinx-coroutines-android and androidx core-ktx):
implementation("aman-dhakar-191:agent-tools-sdk:0.15.0@aar")
```

Extend `AgentToolService`, return your `AgentTool`s, and declare the service with the
`io.github.amandhakar.agenttools.TOOL_SERVICE` action. Give anything that changes something a `confirm` text.

A tool can return small pictures with `ToolResult.withImages(json, images)` (from SDK 0.7.0). They reach the agent as
MCP image content through the bridge. Keep them small (300 KB in all per result), since they travel over a binder.
From SDK 0.13.0, `ToolResult.withFiles(json, files)` sends other small files, such as a short video clip, as MCP
embedded resources (`{type: "resource", resource: {uri, mimeType, blob}}`) under the same 300 KB limit. Whether an
agent can use a video or audio file depends on the agent: one with a sandbox and tools such as ffmpeg or Whisper can
open the file the client saves.

From SDK 0.14.0, a big response travels in pieces (of 50,000 characters from 0.18.1; 100,000 before): the agent app marks its requests with
`params._meta["io.github.amandhakar.agenttools/parts"] = true`, the tool app keeps a long response for up to 2
minutes and answers with `{"agenttools/parts": {id, count, length}}`, and the agent app fetches each piece with the
`agenttools/part` request and joins them. Pass `maxBytes = AgentTools.resultLimitBytes()` to `withFiles` to send up to
10 MB of files to agent apps that take pieces (Agent Bridge 0.14.0 and later); older agent apps get 170 KB, which is
what really fits in one binder reply (0.14.2 makes this the default and answers with an error, not silence, when a
reply is too big).
One-way binder calls to an app share about half a megabyte of buffer, so from 0.18.1 the agent app fetches one piece
at a time, asks again for one that didn't fit, and runs tools that only read one at a time for each app
(`callTool(..., readOnly = true)`). A tool app built with 0.18.1 also tries again when the binder refuses an answer.
Apps on either side built with older SDKs keep working, since neither side sends pieces unless both can.

Every tool app gets the same **Agent access** screen (`AgentTools.openAccessSettings(context)`): the agent apps
allowed, each call with the agent's reason first, full details on tap, **Export** (CSV) and **Clear**. Give it your
app's look by overriding `agent_tools_accent` and `agent_tools_on_accent` in `values/` and `values-night/`; set
`agent_tools_dark_only` to true in an app that is always dark, and `agent_tools_secure` to block screenshots.

To let agents hear about things that happened in your app (a missed call, a new order), return your settings switch
from `eventsEnabled()` and call `AgentEvents.record(context, type, title, data)`. Agent Bridge offers them as
`bridge__get_events`, as MCP resources a client can subscribe to, and, if you turn it on per app, as "Ask Claude"
notifications. See [docs/DESIGN.md](docs/DESIGN.md#event-inbox).

## Releases

Push a `vX.Y.Z` tag or run the Release workflow. It builds cloudflared for Android from source, then the signed APK,
and publishes it as a GitHub release for the private app store. Without signing secrets it uses the experimental key
in `keystore/` (password `experimental`), like the other apps' pre-releases.
