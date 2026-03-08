# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Quick Reference
- **Package**: `com.mclaudio`
- **Build**: `cd /home/james/Mclaudio && ./gradlew assembleDebug`
- **APK**: `app/build/outputs/apk/debug/app-debug.apk`
- **Deploy**: `cp app/build/outputs/apk/debug/app-debug.apk /home/james/spot/apps/mclaudio-debug.apk`
- **No tests**: No test suite exists.
- **MCP Server**: `/home/james/mclaudio-mcp/server.js` (systemd user service: `mclaudio-mcp`)
- **Projects JSON**: `/home/james/spot/apps/mclaudio-projects.json`

## What This App Does
Android voice + text chat client that connects directly to OpenAI's Realtime API via WebSocket. Hands-free design with server-side VAD. Also supports MCP tool servers for giving GPT access to filesystem/shell/git.

## Architecture
- Jetpack Compose + Hilt DI, AGP 9.0.1, Kotlin 2.3.10, JVM 17, minSdk 26
- OkHttp for WebSocket (no JSch — this app talks to OpenAI directly, not via SSH)
- Version catalog in `gradle/libs.versions.toml`

### Data Flow
```
User speaks → AudioManager captures 24kHz PCM16 mono
  → RealtimeClient.sendAudio() base64-encodes and sends via WebSocket
    → OpenAI Realtime API (gpt-realtime-mini, server-side VAD)
      → WebSocket receives events (conversation.item.done, response.output_audio.delta, etc.)
        → ChatViewModel.handleServerEvent() updates UI + AudioManager plays audio
```

### Key Files
- `realtime/RealtimeClient.kt` — WebSocket connection, sends/receives events, parses JSON
- `realtime/RealtimeModels.kt` — All event data classes (client + server)
- `audio/AudioManager.kt` — Mic capture + speaker playback, 24kHz PCM16 mono, callbackFlow
- `mcp/McpManager.kt` — MCP client (Streamable HTTP transport with session management)
- `mcp/McpModels.kt` — MCP data classes
- `ui/chat/ChatViewModel.kt` — Orchestrates voice + text + MCP, owns ChatUiState
- `ui/chat/ChatScreen.kt` — Compose UI with voice button, text input, project selector, debug messages
- `data/AppPreferences.kt` — DataStore for API key, model, voice, projects
- `di/AppModule.kt` — Hilt module

## CRITICAL: OpenAI Realtime API GA Format
The API moved from beta to GA and changed significantly. Do NOT use beta format.

### Session Config (GA)
```json
{
  "type": "session.update",
  "session": {
    "type": "realtime",
    "model": "gpt-realtime-mini",
    "output_modalities": ["audio"],
    "audio": {
      "input": {
        "format": {"type": "audio/pcm", "rate": 24000},
        "turn_detection": {"type": "semantic_vad"},
        "transcription": {"model": "whisper-1"}
      },
      "output": {
        "format": {"type": "audio/pcm"},
        "voice": "alloy"
      }
    }
  }
}
```

### What changed from beta to GA
- **No `OpenAI-Beta: realtime=v1` header** — removed
- **`session.type: "realtime"` required**
- **`output_modalities`** replaces beta's `modalities` — use `["audio"]` or `["text"]`, NOT both
- **`turn_detection`** moved under `audio.input` — use `{"type": "semantic_vad"}`
- **`format` is an object** `{type, rate}` — type is MIME `"audio/pcm"`, NO `channels` field, field is `rate` not `sample_rate`
- **Audio config nested**: `audio.input.format`, `audio.output.format`, `audio.output.voice`
- **Transcription** at `audio.input.transcription.model`

### GA Server Event Types
| Event | Use |
|-------|-----|
| `session.created` | Session established |
| `session.updated` | Session config applied |
| `conversation.item.done` | **Main event for completed responses** — text in `item.content[].text` or `.transcript` |
| `conversation.item.created/added` | Lifecycle, ignore |
| `response.created/in_progress/done` | Response lifecycle |
| `response.output_text.delta` | Streaming text delta |
| `response.output_audio.delta` | Streaming audio delta (base64 PCM16) |
| `response.output_audio_transcript.delta/done` | Audio transcript |
| `response.content_part.added/done` | Content part lifecycle |
| `response.output_item.added/done` | Output item lifecycle |
| `input_audio_buffer.speech_started/stopped` | VAD events |
| `input_audio_buffer.committed` | Audio buffer committed |
| `error` | Error with `error.message` |

### Available Realtime Models
- `gpt-realtime-mini` — cost-efficient (~$0.06-$0.15/min) ← default
- `gpt-realtime` — standard
- `gpt-realtime-1.5` — best quality

## MCP Server Setup
- Server: `/home/james/mclaudio-mcp/server.js` (Node.js, Express, MCP SDK)
- Port: 3001 on WSL (`0.0.0.0:3001`)
- Systemd: `systemctl --user start/stop/status mclaudio-mcp`
- Tools: list_files, read_file, write_file, run_command, git_status, git_diff
- Transport: Streamable HTTP with session management (JSON-RPC over HTTP POST)

## Port Forwarding (WSL → LAN)
- Pattern: `netsh interface portproxy add v4tov4 listenport=PORT listenaddress=0.0.0.0 connectport=PORT connectaddress=<WSL_IP>`
- Get WSL IP: `hostname -I` (first address)
- Needs admin: `powershell.exe -Command "Start-Process netsh -ArgumentList '...' -Verb RunAs -Wait"`
- Existing rules: 22 (SSH), 3001 (MCP), 5000, 8082
- Firewall: `netsh advfirewall firewall add rule name="NAME" dir=in action=allow protocol=TCP localport=PORT`

## Debug Mode
- Currently active: all server events show as grey system messages in chat
- Shows `[EventClassName]` and raw JSON for Unknown events
- To disable: remove `addDebugMessage()` calls in `ChatViewModel.handleServerEvent()`

## Known Limitations
- Deep links (`mclaudio://`) don't work on sideloaded apps — use "Load projects" button instead (fetches from spotandfix.com/apps/mclaudio-projects.json)

## Conventions
- Use Hilt for DI, ViewModels for UI state
- Behavior changes go in remote config (mclaudio-projects.json), not code
- Project selector syncs from spotandfix.com — edit `/home/james/spot/apps/mclaudio-projects.json`
- API key stored locally in DataStore on device
