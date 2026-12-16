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
maven("https://jitpack.io")
// app/build.gradle.kts:
implementation("com.github.aman-dhakar-191.AgentBridge:sdk:v0.1.0")
```

Extend `AgentToolService`, return your `AgentTool`s, and declare the service with the
`io.github.amandhakar.agenttools.TOOL_SERVICE` action. Give anything that changes something a `confirm` text.

## Releases

Push a `vX.Y.Z` tag or run the Release workflow. It builds cloudflared for Android from source, then the signed APK,
and publishes it as a GitHub release for the private app store. Without signing secrets it uses the experimental key
in `keystore/` (password `experimental`), like the other apps' pre-releases.
