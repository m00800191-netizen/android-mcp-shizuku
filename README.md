# android-mcp-shizuku

An Android app that runs a [Model Context Protocol](https://modelcontextprotocol.io) server **on the phone**, so an MCP client (Claude Code, Claude Desktop through a proxy, or any HTTP MCP client) can run shell commands, move files, launch apps, tap and swipe, read the UI tree and take screenshots on that device.

Privileged work goes through [Shizuku](https://shizuku.rikka.app/), so the app needs **no root** and no custom ROM: Shizuku hands the app an adb-shell-equivalent process (uid 2000) after a one-time grant.

- Minimum: Android 10 (API 29)
- Compiled and tested against: Android 15 (API 35); runs on Android 16
- No UI beyond one setup screen: start the server, grant Shizuku, copy the token
- Runs as a foreground service with a persistent notification

## Status

What is proven:

- `./gradlew testDebugUnitTest` passes: 27 JVM tests over the JSON-RPC dispatcher, bearer-token auth, throttling, Host-header policy, shell quoting and the file tools.
- `./gradlew assembleDebug` and `assembleRelease` build cleanly in GitHub Actions (see `.github/workflows/build.yml`).
- A signed release APK is produced by CI from repository secrets.

What is **not** proven: the app has never been run on a physical phone by the author of this repository. Shizuku behaviour, uiautomator timing and foreground-service survival across Doze are all untested on hardware. Treat the first install as a test.

## The tools it exposes

| Tool | What it does | Needs Shizuku |
| --- | --- | --- |
| `shell_exec` | Run a command through `sh -c` as the Shizuku identity (uid 2000, or uid 0 if Shizuku runs as root). Returns exit code, stdout, stderr, timeout flag. | yes |
| `file_read` | Read a file as UTF-8 text or base64, with a byte cap. | no, falls back to Shizuku for paths the app cannot read |
| `file_write` | Write or append text or base64, creating parent directories. | no, same fallback |
| `file_list` | List a directory with sizes and modification times. | no, same fallback |
| `app_list` | List installed apps with package, label, version, system flag and whether it is launchable. | no |
| `app_launch` | Start an app by package (and optional activity), optionally force-stopping it first. | preferred; falls back to `startActivity` |
| `input_tap` | Tap at pixel coordinates. | yes |
| `input_swipe` | Swipe/drag between two points with a duration. | yes |
| `input_text` | Type into the focused field. | yes |
| `ui_dump` | Dump the current UI hierarchy; compact node list (text, content-desc, resource-id, bounds, clickable) plus optional raw XML. | yes |
| `screen_capture` | Screenshot as a PNG image, optionally saved on the phone. | yes |
| `device_state` | Model, Android version, battery, screen/lock state, network transports and addresses, storage, uptime, Shizuku status and server status. | no |

The list is deliberately small and fixed. It is documented in `tools/list`, so a client sees the same table with JSON Schemas.

## Install

### From the APK

```bash
adb install -r mcp-shizuku-1.0.0.apk
```

Or copy the APK to the phone and open it. Android will ask you to allow installing from that app (Settings → Apps → Special access → Install unknown apps). The APK is signed with a project-specific key; updates must be signed with the same key.

### From source

```bash
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

You need JDK 17 and the Android SDK (platform 35, build-tools 35). Android Studio opens the project as-is.

## Set up Shizuku (one time, then after every reboot)

1. Install Shizuku from the Play Store or its GitHub releases.
2. Start it:
   - **Android 11+**: enable Developer options → Wireless debugging, then in Shizuku tap *Pairing* → *Start*.
   - **Any version over USB**: `adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh`
3. Open **MCP Shizuku** → **Grant Shizuku permission** → allow in the Shizuku dialog.

Shizuku dies when the phone reboots, and on Android 11+ also when wireless debugging is turned off. Restart it and the server keeps working; the permission itself is remembered.

## Start the server and point a client at it

Open the app, set the port (default **8765**), tap **Start server**. The server binds `127.0.0.1` only.

The token is generated on first launch. It is the only thing standing between a client and full shell access, so treat it like a password.

### From a computer over USB (recommended)

```bash
adb forward tcp:8765 tcp:8765
```

Now the phone's server is at `http://127.0.0.1:8765/mcp` on the computer, with nothing exposed to Wi-Fi.

**Claude Code:**

```bash
claude mcp add --transport http android http://127.0.0.1:8765/mcp \
  --header "Authorization: Bearer <TOKEN>"
```

**Claude Desktop or any client that only speaks stdio** — bridge with [`mcp-remote`](https://www.npmjs.com/package/mcp-remote):

```json
{
  "mcpServers": {
    "android": {
      "command": "npx",
      "args": [
        "-y", "mcp-remote", "http://127.0.0.1:8765/mcp",
        "--header", "Authorization: Bearer <TOKEN>"
      ]
    }
  }
}
```

**Raw HTTP** (the transport is MCP Streamable HTTP: POST JSON-RPC to `/mcp`):

```bash
TOKEN=<TOKEN>
curl -s http://127.0.0.1:8765/mcp \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}'

curl -s http://127.0.0.1:8765/mcp \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"device_state","arguments":{}}}'
```

`GET /health` answers `{"status":"ok"}` without a token and says nothing else.

### Over the local network (opt-in)

Turn on **Allow connections from the local network**. The server then binds `0.0.0.0` and is reachable at `http://<phone-ip>:8765/mcp`. The token is still required, but the traffic is plain HTTP on the same Wi-Fi, so the token and every result travel in cleartext. Prefer `adb forward`, or put both ends on a VPN.

## Security model

The threat this design takes seriously: **anything that can reach the port and guess the token can run shell commands on the phone.**

What is in place:

- **Token required on every `/mcp` request.** 32 random bytes from `SecureRandom`, base64url, compared with `MessageDigest.isEqual` (constant time). Generated on first launch, rotatable from the app.
- **Loopback by default.** The server binds `127.0.0.1`. Network exposure is an explicit checkbox with a warning, and it is off after a fresh install.
- **Host header allowlist.** A request whose `Host` is neither a loopback name nor one of this phone's own addresses is rejected (403). This is the DNS-rebinding guard recommended for local MCP servers: a web page cannot make the browser reach the phone through a public name that resolves to `127.0.0.1`.
- **Throttling.** Ten bad tokens inside a minute block further attempts for two minutes, so a local port scan cannot brute force at speed.
- **Small surface.** One endpoint, one method family (JSON-RPC), no file upload, no server-initiated streams, no HTML, no CORS-preflight surprises.
- **No credentials at rest beyond the token**, which lives in the app's private `SharedPreferences` (not world readable, not backed up: `allowBackup=false`).

What the token is worth, stated plainly:

- `shell_exec` runs as **uid 2000 (adb shell)**. That is the same power `adb shell` has: install/uninstall apps, read most of `/sdcard`, `pm`, `am`, `settings`, `input`, screenshots, `uiautomator`, `/data/local/tmp`.
- If Shizuku was started with root, the same call runs as **uid 0**. Then the token is effectively a root credential.
- There is no per-tool permission split: a client that can call `device_state` can call `shell_exec`.

What is out of scope:

- A malicious app on the same phone that already has shell or root.
- Physical access to an unlocked phone.
- A compromised MCP client: it holds the token, so it can do everything above.
- Plain-HTTP exposure on a network you do not control (see the LAN section).

If the token leaks, tap **New token** in the app; every client must be updated.

## What Shizuku can and cannot do

Shizuku starts a process with the privileges of adb shell by asking the system's `app_process` to run its server. This app asks Shizuku to run a small user service (`ShellService`) inside that process, so the commands it launches inherit Shizuku's identity.

**Can:** run `pm`, `am`, `cmd`, `settings`, `input`, `uiautomator`, `screencap`, `dumpsys`; read `/sdcard` and most system paths; write `/data/local/tmp`; force-stop and start apps in the background (which ordinary apps cannot do on Android 10+); grant runtime permissions with `pm grant`.

**Cannot:** bypass SELinux, read another app's private data (`/data/data/<pkg>`) unless that app is debuggable, mount or modify system partitions, install system apps, or survive a reboot on its own. Shizuku's server is not a daemon: it is started by adb or by wireless debugging and stops with them.

**When Shizuku is not running** (or permission was revoked):

- `shell_exec`, `input_tap`, `input_swipe`, `input_text`, `ui_dump`, `screen_capture` return an error that says what is wrong and how to fix it.
- `file_read` / `file_write` / `file_list` still work for paths the app itself can reach, and report an error for anything else.
- `app_list` and `device_state` keep working.
- `app_launch` falls back to `startActivity`, which Android may block while the app is in the background.

## Architecture

```
MainActivity (setup: token, port, Shizuku grant)
    └── McpService (foreground service, notification)
            └── McpHttpServer (NanoHTTPD, POST /mcp, bearer auth, Host check)
                    └── McpDispatcher (JSON-RPC 2.0 + MCP methods, pure Kotlin)
                            └── ToolRegistry
                                    ├── ShellTools   ─┐
                                    ├── FileTools     │
                                    ├── AppTools      ├── ShellExecutor
                                    ├── InputTools    │        └── ShizukuShell → IRemoteShell user service (Shizuku starts ShellService in its own process)
                                    └── DeviceTools  ─┘
```

`dev.mmcp.shizuku.core` has no Android imports: the dispatcher, auth, quoting, truncation and Host policy are unit tested on the JVM with a fake shell. `dev.mmcp.shizuku.android` holds the Android-facing pieces.

MCP methods implemented: `initialize`, `ping`, `tools/list`, `tools/call`, `resources/list`, `resources/templates/list`, `prompts/list`, `logging/setLevel`. Notifications get `202 Accepted` with no body, per the streamable HTTP transport.

## Build, test, sign

```bash
./gradlew testDebugUnitTest     # JVM tests
./gradlew assembleDebug         # debug APK, debug-signed
./gradlew assembleRelease       # unsigned unless signing env vars are set
```

Release signing reads four environment variables, so no key material lives in the repository:

```
MCP_KEYSTORE_PATH=/path/to/release.jks
MCP_KEYSTORE_PASSWORD=…
MCP_KEY_ALIAS=…
MCP_KEY_PASSWORD=…
```

CI does the same from repository secrets: `MCP_KEYSTORE_BASE64` (the keystore, base64), `MCP_KEYSTORE_PASSWORD`, `MCP_KEY_ALIAS`, `MCP_KEY_PASSWORD`. Every push builds the tests, the debug APK and the signed release APK, and uploads them as artifacts.

The release key was generated for this project and exists only in this repository's Actions secrets. If those secrets are lost, the next build gets a new key, Android refuses to update the installed app in place, and the phone needs an uninstall and reinstall.

## Known limits and what comes next

- **Untested on hardware.** The first real-device pass should check Shizuku start/stop across reboots, `uiautomator dump` timing, screenshot size, and whether the foreground service survives Doze and battery optimisation.
- **No server-initiated stream.** No progress notifications, no resource subscriptions. Fine for request/response tools, not for long jobs.
- **No MediaProjection fallback** for screenshots without Shizuku.
- **`ui_dump` reads what uiautomator exposes.** Compose UIs with merged semantics can look thin; accessibility labels help.
- **One client at a time** is assumed. Multiple clients work, but there is a single session id and a single throttle bucket.
- **No per-tool permissions.** A future version could add a read-only mode that hides `shell_exec` and `input_*`.
- **Screenshots come back base64 inside JSON-RPC**, so a 1440p PNG is a few megabytes per call.

## License

MIT. See [LICENSE](LICENSE).
