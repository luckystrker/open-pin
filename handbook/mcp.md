# AI access over MCP

open-pin can expose its local archive to an MCP client such as Claude Code or
Codex. The server runs on the phone, inside a foreground service, on the local
Wi-Fi network. It is **read-only** and has no internet path of its own.

> AI access is a local-network feature. It deliberately refuses to start on
> cellular and stops when the phone leaves local Wi-Fi. It is not a remote
> access server and there is no relay, account or vendor cloud.

## 1. Enable it

1. Connect the phone to the same Wi-Fi as the computer running the MCP client.
2. Open **Pin → Advanced → AI access**.
3. Turn the switch on. The status shows `On · port 8765`.
4. Press **Copy setup**. The clipboard now contains a ready JSON block with the
   live token; the token stays masked on screen.

```json
{
  "mcpServers": {
    "open-pin": {
      "url": "http://192.168.1.42:8765/mcp",
      "headers": { "Authorization": "Bearer op_live_..." }
    }
  }
}
```

The address is the phone's IPv4 on the current Wi-Fi and changes when the
network changes. The default port is 8765.

## 2. Client configuration

Add the copied block to the client's MCP configuration. For Claude Code:

```bash
claude mcp add --transport http open-pin http://192.168.1.42:8765/mcp \
  --header "Authorization: Bearer op_live_..."
```

Or paste the `mcpServers` object into the client's settings. The transport is
streamable HTTP without SSE in v1; responses are `application/json`.

## 3. Transport and security

| Property | Value |
|---|---|
| Method | HTTP `POST /mcp` |
| Health | `GET /health` → `{ "ok": true, "name": "open-pin", "version": "0.3.0" }` |
| Auth | `Authorization: Bearer <token>`; constant-time compare |
| Token | 32 random bytes, base64url, `op_live_` prefix, Keystore-backed |
| Bind | the current Wi-Fi IPv4, never cellular or a public interface |
| Limits | body ≤ 1 MB, request timeout 5 s, 120 requests/min per token |
| Audit | client name, tool, status, latency; never arguments, transcripts or tokens |
| Protocol | JSON-RPC 2.0; `2024-11-05` and `2025-03-26` |

Reset the token from **Pin → Advanced → Reset token** to invalidate every client. Copy the
new setup afterwards; the old token fails immediately.

The server keeps only the recent audit rows on the phone. The Pin screen shows
them as **Recent clients** because MCP over HTTP is stateless: these are
clients that called recently, not live connections.

## 4. Tools

All tools are read-only and return JSON text inside the standard MCP content
envelope. No tool writes, sends a network request, or returns audio bytes.

| Tool | Arguments | Returns |
|---|---|---|
| `list_recordings` | `limit?` 1–100, `from?`, `to?` ISO dates | id, title, startedAt, durationMs, status, summary, taskCount |
| `get_recording` | `id`, `includeTranscript?` (default true) | card fields, decisions, tasks, saved memories, transcript, `truncated` |
| `search_archive` | `query`, `limit?` 1–50 | ranked hits with `kind`, `sessionId`, `text`, `rank`, plus citations |
| `list_tasks` | `status?` `open`/`done`/`all` | task rows |
| `list_memories` | `status?` `saved`/`suggested`/`archived`/`all`, `query?` | memory rows |
| `get_day_digest` | `date` `YYYY-MM-DD` | headline, summary, highlights, open tasks, `found` |
| `get_archive_stats` | — | recordings, tasksOpen, memoriesSaved, lastRecordingAt |

Transcripts are capped at 100,000 characters and a truncated result is flagged
`truncated: true`. Search scans at most the first 1,000 FTS matches before
ranking as a local memory-safety cap; a rare term beyond that limit can be
omitted, which the tool description states.

## 5. Errors

| Case | Result |
|---|---|
| Missing/wrong token | HTTP 401 |
| Malformed JSON | JSON-RPC `-32700`/`-32600` as appropriate |
| Unknown method | `-32601` |
| Invalid argument | `-32602` |
| Internal failure | `-32603` |
| Tool failure | `isError: true` with a safe message |

`GET /health` is intentionally unauthenticated and returns no data beyond the
name and version.

## 6. Troubleshooting

| Symptom | Cause / action |
|---|---|
| Switch turns off immediately | Not on local Wi-Fi, or no IPv4; connect to Wi-Fi and retry |
| `401` in the client | Token rotated or copied with a stale setup; copy again |
| Client cannot reach the address | Phone and computer are on different networks, client VPN is on, or a firewall blocks the port |
| Works, then stops | Wi-Fi dropped; the service intentionally stops. If the IPv4 changes (DHCP or roaming) it rebinds to the new address. |
| No recent clients | The client never completed `initialize`, or the audit was cleared |

## 7. What is deliberately missing

- Write tools (`save_memory`, `create_task`, `analyze_recording`) are phase 2
  behind an explicit `allow_writes` switch.
- No SSE, no remote relay, no cloud proxy.
- No audio bytes over MCP.
- No arguments, transcripts or tokens in logs or the audit detail.
