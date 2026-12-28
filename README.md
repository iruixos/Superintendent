<p align="center">
  <img src="assets/icon.png" alt="Superintendent’s green signal box" width="180" height="180" />
</p>

<h1 align="center">Superintendent</h1>

<p align="center">
  <strong>Prepare busy routes when the server has time to spare.</strong>
</p>

<p align="center">
  <a href="https://iruixos.com/#plugins"><img src="https://flat.badgen.net/badge/website/iruixos.com/00a884" alt="Visit the iruixos plugin catalogue" /></a>
  <a href="https://github.com/iruixos/Superintendent/releases/latest"><img src="https://flat.badgen.net/github/release/iruixos/Superintendent/latest?color=00a884&amp;label=release" alt="Latest published release" /></a>
  <a href="LICENSE"><img src="https://flat.badgen.net/badge/license/MIT/f07832" alt="MIT license" /></a>
  <a href="https://github.com/iruixos/Superintendent/releases"><img src="https://flat.badgen.net/github/assets-dl/iruixos/Superintendent/total?color=00a884&amp;label=downloads" alt="GitHub release asset downloads" /></a>
</p>

<p align="center">
  <img src="assets/header.png" alt="A smiling signal box overlooking a railway and a harbour at night." width="100%" />
</p>

Superintendent lets WayBridge prepare destinations during a warp countdown. It lets each player choose how much ambient activity to see at Nexora gates. Operators can check recent tick times and investigate memory use on demand.

**Superintendent 0.1.0** runs on **Paper 26.4.1** with **Java 25**. Tested on build 88 beta. Players can use a vanilla **Minecraft Java Edition 26.4.1** client.

[Install](#install) · [Players](#player-controls) · [Server settings](#server-settings) · [Memory diagnostics](#memory-diagnostics) · [Verify](#verify-the-jar) · [Release notes](RELEASE-NOTES-0.1.0.md)

<img src="assets/section-divider.svg" alt="" width="100%" />

## Install

1. Download `superintendent-0.1.0.jar` and `superintendent-0.1.0.jar.sig` from [release-0.1.0](https://github.com/iruixos/Superintendent/releases/tag/release-0.1.0). [Verify both files](#verify-the-jar).
2. Stop Paper. Check the update folder for an already queued Superintendent update before installing manually. Keep **one** Superintendent JAR in `plugins/` and put the matching signature beside it. Move any older pair outside `plugins/`. Keep your configuration and player data.
3. Start Paper, then run `/version Superintendent` and `/superintendent status`. On a network with Velocity, install Superintendent on each participating Paper server.

Upgrading from `0.1.0-dev.3` keeps the same configuration keys, player preferences and service API. [Courier 0.1.2](https://github.com/iruixos/Courier) can update an installed copy. In an older Courier config, add `Superintendent: true` under `plugins` and run `/icourier reload`. [VanillaPlusSuite 1.6.2](https://github.com/iruixos/VanillaPlusSuite) recognises the signed build in `/plugins`.

<img src="assets/section-divider.svg" alt="" width="100%" />

## Player controls

| Command | What changes for you |
| --- | --- |
| `/superintendent effects` | Check your saved preference. |
| `/superintendent effects reduced` | Hide ambient gate particles. Activation and travel cues still play. |
| `/superintendent effects normal` | Restore the usual ambient particles within the gate’s configured range. |

The permission `superintendent.effects` defaults to all players. Choices are saved in Paper’s player data on that server. Your choice can still be saved while an operator has disabled targeted effects.

<img src="assets/section-divider.svg" alt="" width="100%" />

## Server settings

**Superintendent is optional across the iruixos catalogue.** Every plugin can run without it. WayBridge still checks and completes warps, and Nexora still displays its usual gate effects. Superintendent also runs by itself for tick and memory diagnostics.

| Plugin | Behaviour |
| --- | --- |
| [WayBridge 1.1.2](https://github.com/iruixos/WayBridge) | During the final second of a countdown an eligible trip can begin loading saved destination chunks. When the server is busy or all slots are taken, ordinary departure continues. Access, cancellation and safe landing checks remain in WayBridge. |
| [Nexora 1.4.1](https://github.com/iruixos/Nexora) | Nearby players receive ambient particles according to their saved preference. Gate appearance and travel cues remain independent. |

Edit `plugins/Superintendent/config.yml` and restart Paper. [View the defaults](src/main/resources/config.yml).

| Setting | Default | Effect |
| --- | --- | --- |
| `travel-preparation.enabled` | `true` | Permit optional early loading by participating plugins. |
| `travel-preparation.warm-block-data` | `true` | With WayBridge enabled, let Paper initialise its block-data cache once before the first player joins. This can add startup time. It reads no chunks and skips reloads. |
| `travel-preparation.max-concurrent` | `2` | Limit concurrent preparations across plugins. Whole numbers from 1 to 8 are supported. |
| `ambient-audience.enabled` | `true` | Allow participating plugins to select recipients using player preferences. |

Operators and holders of `superintendent.status` can run `/superintendent status`. The report covers the last 200 ticks, roughly ten seconds at 20 TPS. It shows the 99th percentile, peak, ticks over 50 ms, occupied slots and the number of grants and refusals since startup. A grant records permission to prepare a trip. It does not measure arrival time.

Older configs inherit `warm-block-data: true`. To opt out, add `warm-block-data: false` under `travel-preparation` and restart. Disabling travel preparation also disables the warm-up.

Preparation starts after 20 consecutive ticks at or below 40 ms. A tick of 45 ms or more pauses new grants until the same recovery condition is met. Existing work can finish. Earlier chunk loading can help a cold route, but the first arrival can still hitch.

<img src="assets/section-divider.svg" alt="" width="100%" />

## Memory diagnostics

Operators and the console have `superintendent.memory` by default. Grant it only to trusted administrators. A status permission alone gives no access to memory data.

| Command | Result |
| --- | --- |
| `/superintendent memory` | Current JVM heap, capture status and the most recent completed report. |
| `/superintendent memory start 120` | Start a sample. The default duration is 120 seconds and the range is 30–600 seconds. |
| `/superintendent memory stop` | Finish early and process the sample. |
| `/superintendent memory 2` | Read another page. Each lists up to seven plugins in descending order of estimated allocations. |
| `/superintendent memory show WayBridge` | Inspect a plugin’s total estimated allocations and the allocation site of its oldest sampled object, if available. |
| `/superintendent memory history` | Compare the lowest heap after collection across the last six successful captures, including duration and starting player count. |

<img src="assets/subsection-divider.svg" alt="" width="100%" />

### Reading a sample

Record a baseline after startup. Repeat the same activities with a similar number of players and let pending work finish. Watch for a sustained rise in post-collection lows. Loaded chunks, caches and young collections can all change the baseline.

- **Class metadata** measures JVM metaspace blocks for the main plugin class loader, including hidden classes. It excludes heap objects, native buffers, thread stacks and libraries loaded separately.
- **Allocations per second** estimate how quickly the code creates objects. Most can be collected. An unsampled plugin can still hold memory.
- **Old samples** are objects allocated during the capture and sampled at an age of at least five seconds. The detail view shows the object’s own size and where it was allocated. Another component may keep it alive.
- **Attribution** uses the nearest identified plugin frame on a sampled stack. Shared loaders, unidentified work and missing frames limit what can be attributed. A partial report can understate rates. No row measures exact retained heap or proves a leak.

<img src="assets/subsection-divider.svg" alt="" width="100%" />

### Cost and privacy

[Java Flight Recorder](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.jfr/jdk/jfr/Recording.html) runs only on request. One capture can run at a time. Sampling uses CPU and temporary disk space. Avoid overlapping profilers because JVM recordings can share settings and events.

JFR has a 32 MiB rotation target. Leave extra space for the temporary file in the plugin data directory. A background worker processes and deletes that file. Treat any file left after a crash as private. A failed capture preserves the previous report. Restarting clears the report and history. Superintendent never requests a heap dump or forces a garbage collection.

<img src="assets/section-divider.svg" alt="" width="100%" />

## Verify the JAR

Use a trusted copy of [Superintendent.pem](keys/Superintendent.pem). Compare its fingerprint with an independently trusted copy before using the key for the first time.

```sh
openssl pkey -pubin -in Superintendent.pem -outform DER | openssl dgst -sha256
openssl pkeyutl -verify -rawin -pubin -inkey Superintendent.pem \
  -sigfile superintendent-0.1.0.jar.sig -in superintendent-0.1.0.jar
```

The SHA-256 fingerprint of the DER-encoded public key is `bb3585cdeb65d07d954e864a383daa312c823afd433f0dbee03e3d649ccca565`. A valid signature covers the complete JAR. Keep the detached signature alongside its original file.

<img src="assets/section-divider.svg" alt="" width="100%" />

## Build and integrate

Run `mvn clean verify` with JDK 25 and Maven. The plugin artifact is `target/superintendent-0.1.0.jar`. Building locally does not produce an official release signature.

Declare only a soft dependency if load order matters. Keep classes that use the optional API isolated from normal startup. Resolve [SuperintendentService](src/main/java/com/iruixos/superintendent/api/SuperintendentService.java) through Bukkit’s services manager on the server thread, using the installed provider’s service type. Fall back to ordinary behaviour whenever the provider is absent, disabled or incompatible, the service disappears or a permit is declined.

Close a granted permit when all admitted reads have settled, even after cancellation. Closing is idempotent and safe on a completion thread. Keep permissions, safety checks and gameplay decisions in the initiating plugin.

<img src="assets/subsection-divider.svg" alt="" width="100%" />

### Field checks

Compare the same cold route from copies of one saved world with preparation enabled and disabled. Measure time from countdown expiry until the destination is usable, alongside ticks exceeding 50 ms. Repeat after the first arrival. Check cancelled trips and obstructed exits.

Place two players by the same gate with different effects preferences. Check idle particles separately from activation and travel. Compare client frame times and transferred bytes over equal windows. Packet counts alone cannot predict frame rate or bandwidth savings.
