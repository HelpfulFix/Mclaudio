# CLAUDE.md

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
- `ui/theme/Theme.kt` — Dark theme
- `data/AppPreferences.kt` — DataStore for API key, model, voice, projects
- `data/Project.kt` — Project data class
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
    "audio": {
      "input": {
        "format": {"type": "pcm16", "channels": 1, "sample_rate": 24000},
        "transcription": {"model": "whisper-1"}
      },
      "output": {
        "format": {"type": "pcm16", "channels": 1, "sample_rate": 24000},
        "voice": "alloy"
      }
    }
  }
}
```

### What changed from beta to GA
- **No `OpenAI-Beta: realtime=v1` header** — removed
- **`session.type: "realtime"` required**
- **No `modalities` field** — removed from session config
- **No `turn_detection` field** — removed from session config
- **`format` is an object** `{type, channels, sample_rate}` not a string `"pcm16"`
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

## Port Forwarding (morgo11/WSL → LAN)
- WSL IP: 172.31.200.221
- Windows LAN IP: 192.168.0.126 (Wi-Fi)
- Pattern: `netsh interface portproxy add v4tov4 listenport=PORT listenaddress=0.0.0.0 connectport=PORT connectaddress=172.31.200.221`
- Needs admin: `powershell.exe -Command "Start-Process netsh -ArgumentList '...' -Verb RunAs -Wait"`
- Existing rules: 22 (SSH), 3001 (MCP), 5000, 8082
- Firewall: `netsh advfirewall firewall add rule name="NAME" dir=in action=allow protocol=TCP localport=PORT`

## Debug Mode
- Currently active: all server events show as grey system messages in chat
- Shows `[EventClassName]` and raw JSON for Unknown events
- To disable: remove `addDebugMessage()` calls in `ChatViewModel.handleServerEvent()`

## Current Status / Known Issues
- Session connects successfully (SessionCreated fires)
- Audio capture works (VAD speech_started/stopped events fire)
- Text input sends conversation.item.create + response.create correctly
- **Last fix**: `audio.input.format` changed from string `"pcm16"` to object `{type:"pcm16", channels:1, sample_rate:24000}` — was causing "Invalid type" error and empty responses
- **Needs testing**: Whether responses now contain actual text/audio after the format fix
- Deep links (`mclaudio://`) don't work on sideloaded apps — use "Load projects" button instead (fetches from spotandfix.com/apps/mclaudio-projects.json)

## Conventions
- Use Hilt for DI, ViewModels for UI state
- Behavior changes go in remote config (mclaudio-projects.json), not code
- Project selector syncs from spotandfix.com — edit `/home/james/spot/apps/mclaudio-projects.json`
- API key stored locally in DataStore on device
