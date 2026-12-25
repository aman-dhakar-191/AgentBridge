# Agent Tools SDK and Agent Bridge: design

## Goal

Any app on an Android phone can offer **tools** (search my contacts, call a number), and any **agent app** on the
same phone can find and call them, with the user deciding who may call what. Until an agent app (for example the
Claude app) supports this natively, **Agent Bridge** carries the tools to Claude as one remote MCP connector.

```
Claude (cloud) ──https──> Cloudflare tunnel ──> Agent Bridge (MCP server on 127.0.0.1)
                                                    │  binder (MCP JSON-RPC messages)
                                                    ├──> Contacts  (AgentToolService)
                                                    └──> any other app with the SDK
```

## Why not Android AppFunctions

Google's AppFunctions (`androidx.appfunctions`, platform API `android.app.appfunctions`) covers the same idea, but
as of December 2026 it doesn't fit:

- **Callers:** discovering and calling another app's AppFunctions needs `EXECUTE_APP_FUNCTIONS`, which Android's
  own docs call privileged and grant "only to authorized system assistants". A store-installed agent app such as
  Agent Bridge, or the Claude app, can't hold it. Source: developer.android.com/ai/appfunctions (FAQ).
- **Android version:** Android 16 (API 36) and up only.

**Decision:** keep a separate, small SDK that works on Android 10+ for any caller the user approves, and use MCP's
message shapes so it maps one-to-one onto MCP and, later, onto AppFunctions. If AppFunctions opens to third-party
agents, an app can expose the same tools both ways (an adapter in the SDK), and nothing changes for agents that
already speak this protocol.

## Protocol

- **Discovery:** an app declares an exported service with the intent action
  `io.github.amandhakar.agenttools.TOOL_SERVICE` (optional `<meta-data>` `io.github.amandhakar.agenttools.DESCRIPTION`).
  Agents find all of them with one `PackageManager.queryIntentServices` call. The SDK's manifest adds the matching
  `<queries>` entry for Android 11+ package visibility.
- **Transport:** one AIDL method, `oneway handle(String request, IAgentToolCallback callback)`. The request and the
  response are MCP JSON-RPC messages (protocol revision 2025-06-18): `initialize`, `ping`, `tools/list`,
  `tools/call`. Notifications (no `id`) get an empty response.
- **Tool shape:** exactly MCP's: `name`, `title`, `description`, `inputSchema` (JSON Schema),
  `annotations.readOnlyHint/destructiveHint`; results are `{content:[{type:"text",...}], structuredContent?, isError}`.

## Who may call what

- **Per-caller approval, in the tool app.** The first time an app calls, the tool app (not the caller) shows a
  notification: "Let Agent Bridge use Contacts?" with Allow / Don't allow. The approval is stored in the tool app,
  pinned to the caller's package name **and signing certificate**, so a look-alike app can't reuse it. Apps with a
  shared user id are refused. The user sees and removes approvals in `AgentAccessActivity`
  (`AgentTools.openAccessSettings(context)`).
- **Confirm before acting.** A tool with `confirm = { args -> "Call Ravi (+91 …) now?" }` shows a notification
  before every run and does nothing unless the user says yes within 2 minutes (the button says "Send", "Call" and so
  on when the tool's title starts with a verb, else "Do it"). The agent's reason is the headline, with the action
  under it. Swiping it away is "no answer", not "Cancel", and a question that times out leaves a quiet note. Use it for anything that changes
  something or reaches someone.
- The notification receiver isn't exported, so no app can answer for the user.
- **What an app exposes is its own choice.** Lumora's Private Space is never exposed: Lumora has no tools in this
  version, and any future Lumora tools must not read Private Space.

## Agent Bridge

- **Look:** the app design guide: its own teal accent, Outfit and Manrope, a large title that shrinks on scroll.
- **Connector tab (first):** one big button that says whether Claude can reach the phone (Live, Connecting, Paused,
  or why it can't, with "Try again"). Under it, a row for each settings page,
  then the activity log, reason first, with Export and Clear. While it starts, the "Light stream" animation takes
  the button's place (phone, lock, tick), holding on the lock until the address is live and turning red on a failure.
- **Apps tab:** every app that offers tools, whether it allowed the bridge, and on its own page its tools.
- **Console tab:** pick any tool, fill in a form made from its input schema, run it and read the result. This is the
  test agent: it goes through exactly the same SDK path as Claude's calls.
- **Connection:** the notification and the Quick Settings tile read the same state as the big button.
- **Connector service:** a foreground service runs
  - an MCP server (Streamable HTTP, JSON responses, no server-sent stream) on `127.0.0.1:8765` only, and
  - `cloudflared`, built from Cloudflare's source for Android in CI and shipped inside the APK.
  The connector URL is `https://<tunnel>/mcp/<secret>`. The secret is 24 random bytes; anyone with the URL can call
  the tools the user allowed, so it can be regenerated. `Authorization: Bearer <secret>` on `/mcp` works too.
  Tool names are `<app>__<tool>` (for example `contacts__search_contacts`).
- **Quick tunnel** (default, no account): the address changes every time the connector starts, so the connector in
  Claude must be edited after each restart. **Named tunnel** (free Cloudflare account plus a domain on Cloudflare):
  paste the tunnel token and hostname for a fixed URL.

## Using the SDK in an app

```kotlin
// settings.gradle.kts, dependencyResolutionManagement.repositories:
// the SDK is attached to each AgentBridge release as agent-tools-sdk-<version>.aar
ivy("https://github.com/aman-dhakar-191/AgentBridge/releases/download/") {
    patternLayout { artifact("v[revision]/[artifact]-[revision].[ext]") }
    metadataSources { artifact() }
    content { includeGroup("aman-dhakar-191") }
}
// app/build.gradle.kts (the SDK also needs kotlinx-coroutines-android and androidx core-ktx):
implementation("aman-dhakar-191:agent-tools-sdk:0.2.0@aar")
```

```kotlin
class MyTools : AgentToolService() {
    override fun tools() = listOf(
        AgentTool(
            name = "search_notes",
            description = "Finds notes whose title or text contains the query.",
            inputSchema = schema { string("query", "Words to look for", required = true) },
        ) { args -> ToolResult.json(search(args.getString("query"))) },
    )
}
```

```xml
<service android:name=".MyTools" android:exported="true">
    <intent-filter><action android:name="io.github.amandhakar.agenttools.TOOL_SERVICE" /></intent-filter>
    <meta-data android:name="io.github.amandhakar.agenttools.DESCRIPTION" android:value="Notes: search and read" />
</service>
```

## Event inbox

Agents can only call apps; an app can't start a conversation. So apps keep an inbox of events and agents read it
when they check.

- An app records with `AgentEvents.record(context, "missed_call", "Missed call from Ravi", data)` only while the user
  has events turned on in that app, and returns that switch from `AgentToolService.eventsEnabled()`.
- Events stay in the app's own files on the phone: the last 200, at most 14 days old. Each has an id that only grows.
- `events/list` (params `after`, `limit`) returns them, behind the same per-caller approval as tools. It isn't an MCP
  method; apps whose events are on list `agentEvents` under `capabilities.experimental` in `initialize`.
- Agent Bridge adds two tools of its own: `bridge__get_events` (unseen events from every app, oldest first, plus a
  cursor) and `bridge__mark_events_seen(cursor)`. What has been seen is kept per app in the bridge.
- Nothing leaves the phone until an agent asks, and the bridge only answers while its connector is on.
- When an app records an event, the SDK sends `io.github.amandhakar.agenttools.EVENTS_CHANGED` (extra: the app's
  package) to each agent app the user allowed. It carries no content. Agent apps that care declare a receiver.

### Live events over MCP (subscriptions)

The bridge also offers each app's events as an MCP resource, `events://<app>`, and declares
`resources: {subscribe: true, listChanged: true}`.

- `initialize` starts a session and the reply carries `Mcp-Session-Id`. An id the bridge doesn't know (it restarted)
  is taken on rather than refused with 404, so clients that don't start over on 404 keep working.
- `resources/subscribe` and `resources/unsubscribe` with a `uri` are kept per session.
- `GET /mcp` with `Accept: text/event-stream` and the session id opens a Server-Sent Events stream. When an app pings
  the bridge, every session subscribed to its resource gets `notifications/resources/updated`; when an app's events
  appear for the first time, every session gets `notifications/resources/list_changed`. Messages that come while no
  stream is open wait (up to 50) for the next one. A comment line keeps the stream alive every 20 seconds.
- Every session start, subscribe, stream and notification is written to the Console tab's "Sessions and
  subscriptions" log, so you can see what a client really does.

Whether a client acts on these notifications is up to the client. Claude might list resources, subscribe, or do
neither.

### Ask Claude notifications

Per app, off by default: when that app records an event, the bridge reads the new events from it and shows each in
a notification with an "Ask Claude" button. The button opens the Claude app (`com.anthropic.claude`) with a message
about the event typed in, using the standard share intent, or the share sheet if Claude doesn't take shared text.
The user still presses Send.

## Activity log

Every tool call an agent app makes is logged by the SDK in the app it reached, and the bridge logs the calls that
came through its connector:

- which agent (app, or the MCP client's name in the bridge), which tool, when, how long it took, short arguments,
  and the outcome: done, declined on the phone, no answer on the phone, not allowed, or error with its message;
- why: every tool's schema gets an optional `reason` argument ("Why you are making this call ... for the user's
  activity log"). The SDK takes it out of the arguments before the tool runs, so tools never see it.

Logs stay on the phone, outside Android's backup: the last 300 calls, at most 30 days. Besides the short summary,
the SDK keeps the whole of what was sent and what came back, up to 16,000 characters each per call (pictures and files
are noted by type and size, not kept). `AgentActivityLog.all()`, `details()` and `clear()` let an app show it in its
own settings. The SDK's Agent access screen shows it on a timeline, and its Export button shares it as a CSV file
through the share sheet, only when the user taps it. The bridge shows its own log on the Connector tab.

## Known limits

- Built and unit-tested in CI only so far; not yet run on a phone.
- The phone must be on and online for Claude to reach it, and the connector uses some battery.
- `cloudflared` is about 35 MB, so the APK is large.
- A tool call that waits for the user's tap can take up to 2 minutes; agents may time out sooner.

## Checking that the public address is live

cloudflared logs "Registered tunnel connection" as soon as it reaches Cloudflare, but since mid-December 2026
Cloudflare has sometimes taken 5 to 20+ minutes to publish a new quick-tunnel address in DNS
(cloudflare/cloudflared issue 1835). Until then the address gives "not found" (NXDOMAIN), and a resolver that
looked too early can keep that answer cached for a while after the address goes live.

So the bridge no longer says "Connected" on registration. `AddressCheck` asks public DNS-over-HTTPS resolvers
(Cloudflare, then Google) whether the address exists, then calls `/health` through it. The Connector tab shows
"Not live yet" until both pass, and keeps checking every 2 minutes after. A quick-tunnel address that is still
unpublished after 30 minutes is replaced by restarting cloudflared. A named tunnel (your own domain) avoids the
problem, because its address and DNS record never change.

## Turning off the phone confirmation

`AgentConfirmations` keeps one switch per tool (on by default). With it off, a tool that has `confirm` runs
without the notification, so the agent's own approval is the only check, and anyone who can reach the agent
(or the bridge's connector address) can run it. Apps show this as a setting with that warning.
`AgentTools.callingAgentLabel()` gives the calling agent's name inside `run`, so an app can show who is acting.
