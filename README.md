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

- `POST /mask` sets the client block mask. Send `mode` as `blacklist` to hide blocks inside the boxes, `whitelist` to hide blocks outside them, or `off` to restore hidden blocks. Supply optional `boxes` as arrays of `[x1,y1,z1,x2,y2,z2]`. Corners are inclusive and can be supplied in either order. Use a box with identical corners for a single position. Requests with a `positions` field return HTTP 400. The sum of the box volumes, counting overlaps, is capped at 64,000,000 blocks. Larger requests return HTTP 400. The response includes `ok`, `mode`, the number of `boxes`, `volume`, the number of currently `hidden` blocks, and the client-thread diff time in `ms`.
- `GET /mask` returns `ok`, `available` (always true), `mode`, the normalized `boxes`, and the current `hidden` count. The selection persists when opening another replay. Entity and particle masking are possible follow-up work.

`GET /status` includes `api_version` (currently `1`), the bridge–host HTTP contract version.

## License

GPL-3.0-only, see [LICENSE](LICENSE).

Replay Mod (GPL-3.0) and Flashback (all rights reserved, no redistribution) are compile-only dependencies from Modrinth Maven. They are never bundled or redistributed: built jars contain only `dev.mcreplay.bridge` classes. Users install the replay mod themselves.
