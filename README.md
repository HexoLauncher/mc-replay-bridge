# mc-replay-bridge

A Fabric client mod that lets [mc-replay-lib](https://github.com/HexoLauncher/mc-replay-lib)'s editor render real preview frames. It runs inside a hidden Minecraft client, drives **Replay Mod** or **Flashback** playback, and serves frames (color, optionally depth) over a localhost HTTP API. mc-replay-lib talks to it only over that API.

## Supported versions

One [Stonecutter](https://stonecutter.kikugie.dev) source tree builds one jar per Minecraft version: 1.20.1, 1.21.1, 1.21.4, 1.21.5, 1.21.6, 1.21.8, 1.21.10, 1.21.11, 26.1.2, 26.2, 26.3 and 26.4. Pinned replay-mod and loader versions are in `versions/<version>/gradle.properties`.

- 1.20.1 drives Replay Mod; 1.21.1–1.21.10, 26.1.2, 26.2 and 26.4 drive Flashback.
- 1.21.11 and 26.3 include both and use whichever replay mod is installed.

## Build

Gradle runs on Java 25 and fetches the 17/21/25 toolchains itself.

```sh
./gradlew build            # all versions -> versions/<version>/build/libs/
./gradlew :26.3:build      # one version
```

## HTTP API

- `POST /mask` sets the client block mask. Send `mode` as `blacklist` to hide blocks inside active boxes, `whitelist` to hide blocks outside active boxes, or `off` to restore hidden blocks. With no active boxes, both modes leave all blocks visible. Each entry in the optional `boxes` array is either an always-active `[x1,y1,z1,x2,y2,z2]` or an object with `box` and optional `from_ms` and `to_ms` bounds in replay time. The start is inclusive and the end is exclusive. Omit a bound or pass `null` for an open end. If both are present, the start must precede the end. Corners are inclusive and can be supplied in either order. Requests with a `positions` field return HTTP 400. The sum of all scheduled volumes, counting overlaps, is capped at 64,000,000 blocks. The response includes `ok`, `mode`, the number of `boxes`, `volume`, the number of currently `hidden` blocks, and the client-thread diff time in `ms`.
- `GET /mask` returns `ok`, `available`, `mode`, the full normalized schedule in `boxes`, zero-based `active` indices at the current replay time, and the current `hidden` count. The schedule persists when opening another replay.
- `POST /close` leaves the replay world and releases the recording file before returning `{"ok":true,"closed":true}`. If no replay is open, it returns `{"ok":true,"closed":false}`. Call it before replacing an open recording, then use `POST /open` to load the updated copy. Returns HTTP 409 during export.
- `POST /export` accepts `{"output":"<absolute .mp4 path>","width":1280,"height":720,"fps":30,"start_ms":1000,"end_ms":7000}` and returns HTTP 202 with `{"ok":true}`. Use a new filename in an existing directory, even dimensions between 2 and 8192, and an integer frame rate between 1 and 240. The open replay needs a camera path. The interval is in replay time. Flashback rounds each bound up to a 50 ms tick and uses the active scene's camera track. Replay Mod maps the bounds through its forward timestamp path and uses the camera timeline's native interpolation. Both use their native exporters for H.264 MP4, with the block mask evaluated at each frame's replay time. Flashback accepts optional `"audio":true` for stereo AAC. Replay Mod exports silent video and needs FFmpeg. Set `MCREPLAY_BRIDGE_FFMPEG` to an executable path at client launch or use Replay Mod's game-directory and PATH search. Invalid requests return HTTP 400.
- `GET /export` returns `state` (`idle`, `preparing`, `rendering`, `encoding`, `done`, `failed`, or `cancelled`), `frame`, `frames`, `output`, `error`, and `elapsed_ms`. `frames` is zero until the native exporter reports a total. `POST /export/cancel` returns `{"ok":true}` and requests cancellation at the next native frame boundary. Status and cancel remain available while the renderer runs. During an export, another export request and POSTs to `/frame`, `/open`, `/quick`, and `/mask` return HTTP 409.

`GET /status` includes `api_version` (currently `1`), the bridge–host HTTP contract version, and `export: true`.

## License

GPL-3.0-only, see [LICENSE](LICENSE).

Replay Mod (GPL-3.0) and Flashback (all rights reserved, no redistribution) are compile-only dependencies from Modrinth Maven. They are never bundled or redistributed: built jars contain only `dev.mcreplay.bridge` classes. Users install the replay mod themselves.
