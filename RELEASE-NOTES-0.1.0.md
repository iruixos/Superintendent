# Superintendent 0.1.0

![Superintendent 0.1.0 Release](assets/releases/superintendent-0.1.0.png)

**First signed main release** for Paper 26.4.1 on Java 25. Tested with build 88 beta.

Superintendent is optional. All other iruixos plugins work on their own, and you can run Superintendent alone for diagnostics.

- WayBridge can start loading an eligible destination in the last second of a countdown. New preparations pause on a slow tick and resume after 20 healthy ticks. Ordinary travel and safe landing checks remain in WayBridge.
- With WayBridge enabled, Superintendent prepares Paper’s block data once during startup. This can reduce the first warp hitch without loading a destination. Set `warm-block-data: false` under `travel-preparation` to opt out.
- `/superintendent effects reduced` hides ambient Nexora gate particles for you. `normal` restores them. The choice survives reconnects. Neighbouring gates reuse the same preference lookup.
- `/superintendent status` shows recent tick health and whether all travel slots are occupied.
- `/superintendent memory start 120` records a sample on demand. Reports normally need one pass over the recording. Operators can page through results, inspect a plugin by name and compare six recent summaries. The previous report survives a failed capture.

## Upgrading

[Verify the signature](README.md#verify-the-jar). With Paper stopped, replace any development JAR with the single `superintendent-0.1.0.jar` and place `superintendent-0.1.0.jar.sig` beside it. Keep your existing config and player data. Restart and check `/version Superintendent`.

Courier 0.1.2 can update an installed copy. For an older Courier config, add `Superintendent: true` under `plugins` after upgrading Courier. VanillaPlusSuite 1.6.2 recognises this signed release in `/plugins`.

[Operator guide](README.md) · [Public key](keys/Superintendent.pem) · [Source tag](https://github.com/iruixos/Superintendent/tree/release-0.1.0)
