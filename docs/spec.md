# Raijin: Hypixel SkyBlock Modding Platform Specification

## 1. Overview and Goals

This document specifies Raijin, a Fabric-based modding platform for modern Hypixel SkyBlock. Raijin targets two concrete failures in the current ecosystem.

For developers, writing Minecraft mods requires slow rebuilds, full game restarts, and fragile Mixins that break on every Minecraft update. Unhandled exceptions crash the client and interrupt testing.

For players, running a modern SkyBlock setup means installing several overlapping mods, configuring separate options menus, and aligning conflicting HUD editors.

The platform solves both problems through four core design choices:

- Modules are written in Kotlin or Java against a version-independent SDK and run inside isolated, hot-reloadable classloaders with per-feature crash isolation.
- Players configure SkyBlock through one unified, searchable options menu and one shared HUD editor. Players enable a canonical feature and pick which module supplies the implementation.
- Modules are open source, distributed from Git repositories through a signed build pipeline, and constrained by a bytecode sandbox with explicit permission prompts.
- Player capabilities stay within vanilla client limits, with zero outgoing packet spoofing or input automation.

## 2. System Architecture

The platform splits into four layers so Minecraft version churn does not break modules and untrusted module code stays isolated from client internals.

```mermaid
flowchart TD
    MC["Minecraft Client on Fabric 26.3 or 26.4"]
    ADAPTER["Version Adapter Layer with Host Mixins"]
    CORE["Raijin Host Core"]
    PARSER["Thin SkyBlock Data Parser"]
    UI["Unified Catalog, Config, and HUD Host"]
    SANDBOX["Bytecode Verifier and Isolated ClassLoaders"]
    LIBS["Sandboxed Library Modules"]
    MODS["Sandboxed Feature Modules"]
    ALPHA["Opt-in Alpha Mixin Loader"]
    REG["Git Provenance Registry"]

    MC --> ADAPTER
    ADAPTER --> CORE
    CORE --> PARSER
    CORE --> UI
    CORE --> SANDBOX
    PARSER --> SANDBOX
    UI --> SANDBOX
    SANDBOX --> LIBS
    LIBS --> MODS
    REG --> SANDBOX
    ALPHA -. "Restart Required, Unsandboxed" .-> MC
```

The Fabric host mod ships one build per supported Minecraft version. The version adapter translates Minecraft internals into stable SDK interfaces. Feature modules and library modules link only against the SDK and never import `net.minecraft.*` classes directly, except inside the segregated alpha Mixin channel.

## 3. Minecraft Version Support Policy

The platform supports two Minecraft versions at a time on Fabric:

- The mainstream version that most SkyBlock players currently run, such as 26.3.
- The latest version that early adopters and mod authors are migrating to, such as 26.4.

When Hypixel and the player base move forward, the oldest supported version drops out of the active two-version window. Because standard modules target the stable platform SDK, a single compiled module bundle runs across both supported Minecraft versions without recompilation.

## 4. Module Runtime, Hot Reload, and Crash Isolation

### Language and Packaging

Modules are compiled Kotlin or Java bytecode packaged as a signed archive containing classes, resources, bundled third-party dependencies, and a manifest file.

### Isolated ClassLoaders and Lifecycle

Each module loads into its own child-first isolated `ClassLoader`. The loader delegates only to an allowlisted subset of the JDK, the platform SDK, and the explicit exported packages of declared library module dependencies.

Every module and feature implements a structured lifecycle:

- `onLoad` initializes static metadata and validates configuration schemas.
- `onEnable` registers hook listeners, HUD widgets, keybinds, and commands.
- `onDisable` tears down all registrations, cancels scheduled tasks, and releases GPU textures or buffers owned by the module.

The platform tracks every listener, render callback, scheduled task, and GPU resource per feature. Unloading or disabling a feature automatically sweeps any leaked registrations so old classes can be garbage collected.

### Hot Reload

During local development, a file watcher or Gradle task rebuilds changed module bytecode and signals the running host over localhost. The host runs `onDisable` on the affected module, discards its `ClassLoader`, runs the bytecode verifier on the new archive, constructs a fresh `ClassLoader`, restores persisted config values, and runs `onEnable`. Minecraft stays running throughout the reload cycle.

### Per-Feature Crash Isolation

Every event dispatch, hook callback, and render pass executes inside a host exception boundary keyed to the active feature. If a feature throws an unhandled exception:

- The host catches the error and prevents the Minecraft client from crashing.
- A circuit breaker disables only the failing feature while keeping sibling features and other modules active.
- The host prints a clickable stack trace and failure summary in local chat and the dev console.
- The developer fixes the code and triggers a hot reload to reset the circuit breaker and re-enable the feature.

## 5. Hook System, Rendering API, and Alpha Mixins

### Stable Host-Owned Intercept Hooks

Standard modules cannot ship raw Mixins. The platform host owns all production Fabric Mixins for each supported Minecraft version and exposes typed, hot-reloadable intercept hooks through the SDK.

| Hook Domain | Capabilities Exposed to Modules |
| :--- | :--- |
| World and Entities | Entity outline glow, tint overrides, nametag formatting, block highlight overlays, sound intercepts |
| Containers and Items | Custom tooltip lines, slot background and border overlays, item count or badge overlays, GUI click validation and cancellation |
| Chat and Titles | Incoming chat rewrite or cancellation, action bar and title filtering |
| Vanilla HUD | Hide or reposition vanilla HUD elements such as scoreboard, boss bar, hearts, or armor |
| Input and Keybinds | Platform-managed keybind listeners, GUI key and scroll events |

### Version-Independent Rendering API

Modules have first-class 2D and 3D rendering access without touching version-specific OpenGL, Vulkan, or Minecraft `RenderSystem` internals.

The 2D HUD API provides batched rectangles, rounded boxes, gradients, text with custom fonts and shadows, item stack icons, textures, scissor clipping, and matrix transforms inside a safe draw context.

The 3D world rendering API provides depth-tested and through-wall boxes, outlines, lines, beacons, floating text waypoints, and custom vertex meshes bound to managed platform shaders. All GPU allocations tie back to the owning feature lifecycle and release automatically on disable or reload.

### Opt-in Alpha Proposed Hooks

When a developer needs a Minecraft hook that the core platform does not yet expose, they can test it in an alpha module before the hook merges into the next major platform release.

Because raw Mixins transform Minecraft classes at startup and run inside Minecraft's classloader, alpha proposed hooks follow strict isolation rules:

- Alpha modules live in a separate experimental channel and never appear in default Feature Catalog searches.
- Installing an alpha module with raw Mixins requires the user to flip an explicit unsafe-alpha setting, accept a prominent warning explaining that raw Mixins bypass the sandbox, and restart Minecraft.
- Active alpha Mixin modules display a persistent warning indicator in the platform UI.
- Alpha hooks are intended as temporary staging for an open pull request against the core platform repository. Once the core PR ships a safe host-owned hook, the module migrates back to the standard sandboxed channel.

## 6. Thin SkyBlock Data Layer and Shared Library Modules

### Thin Built-in Parser

The platform core stays lean by providing structured access to low-level Hypixel and Minecraft state without embedding heavy game-mode solvers. The built-in parser exposes:

- Hypixel Mod API events for current server, island type, mode, and party info.
- Parsed SkyBlock item wrappers with SkyBlock ID, reforges, enchants, stars, rarity, lore lines, and structured custom data.
- Normalized scoreboard lines, tablist entries, boss bars, and incoming chat components.
- Read-only snapshots of open containers, inventory slots, nearby entities, and world blocks.

### Shared Library Modules

Complex domain logic such as dungeon room scanning, Kuudra phase tracking, slayer state machines, or garden crop math lives in community-maintained library modules.

Sandboxed modules can declare exported public API packages in their manifest. Other modules declare versioned dependencies on those library modules, and the host wires their isolated classloaders together using semantic version resolution.

Modules may also bundle third-party Maven libraries. Every class inside a bundled dependency passes through the exact same bytecode sandbox verifier as module code.

## 7. Feature-First UX, Unified HUD, and Config Schema

### Hybrid Feature Taxonomy

The platform resolves overlapping mods through canonical feature slots.

The platform maintains a curated registry of canonical feature IDs for established SkyBlock features, such as `dungeon.map`, `dungeon.terminal_solvers`, `slayer.boss_timer`, and `auction.price_tooltip`. Multiple modules can declare that they implement the same canonical slot. Only one provider per mutually exclusive canonical slot stays active at a time.

When Hypixel ships a new update before the core taxonomy adds a slot, modules can self-declare custom feature IDs under their own namespace, such as `acme.foraging_tracker`. Popular self-declared features can later be promoted into canonical slots with alias mapping so existing configs stay intact.

### ClickGUI Layout, Modules Overlay, and General UI Tint

The in-game interface uses a floating ClickGUI designed for fast toggling and zero redundant navigation:

- Draggable, collapsible category columns float over the live game viewport. Left-clicking a feature row toggles it. Right-clicking expands its settings inline with compact toggles, mode cyclers, and full-row fill-bar sliders. Clicking the provider row opens a compact swap menu to switch installed providers or install verified alternatives from Git.
- One slim bottom dock holds global search, the Modules overlay trigger, HUD editor entry, profile switching, and a local Dev indicator when a watcher is attached.
- The Modules overlay opens as a compact accordion drawer for players who want to inspect provenance, manage shared libraries, paste a Git repository URL, or enable an entire pack at once. Selecting a single feature from a category column installs the module if needed and leaves its other bundled features disabled by default.
- General UI Tint lets players customize the global accent color, active row highlight, slider fill, HUD selection outline, and optional panel surface tint intensity from `General` in the ClickGUI. Modules can read the active theme tint tokens through the SDK so HUD widgets match the ClickGUI, while semantic status colors for verified builds, sandbox warnings, and alpha Mixins stay reserved for safety clarity.

### Unified HUD Editor and Shared Anchors

Every HUD-rendering feature registers named HUD widgets with the platform host. Players move, scale, snap, and align all widgets across all modules inside one shared HUD editor.

Canonical feature slots define shared anchor keys. When a player switches their `dungeon.map` provider from Module A to Module B, the host preserves the existing screen anchor, coordinates, and scale factor so the player does not have to rebuild their layout.

### Declarative Config Schema

Modules do not draw fragmented custom settings menus. Each feature declares its configuration fields through a typed platform config schema supporting toggles, sliders, dropdowns, color pickers, keybinds, text inputs, and live preview widgets. The host renders all module settings inside one unified, searchable options screen and handles persistence, profiles, and import or export.

## 8. Security, Permissions, and Vanilla-Only Enforcement

### Static Bytecode Verifier

Before loading any standard module or bundled dependency, the host inspects every class file using bytecode verification. The verifier rejects bytecode that references:

- `java.lang.reflect`, `java.lang.invoke` unsafe handles, `sun.misc.Unsafe`, `java.lang.Runtime`, or `java.lang.ProcessBuilder`.
- `java.io.File`, `java.nio.file`, `java.net.Socket`, `java.net.URL`, or any raw filesystem and network classes outside platform SDK wrappers.
- Minecraft authentication, session token, account, or Netty packet pipeline classes.
- Custom `ClassLoader` creation or thread creation outside host-managed executors.

### Explicit Permission Manifest

Modules declare every sensitive capability in their manifest. The UI presents plain-language permission prompts before install and blocks any runtime call lacking an approved grant.

| Capability | Access Model |
| :--- | :--- |
| Scoped Storage | Each module receives an isolated data folder through the SDK. Access outside that directory is impossible. |
| Network HTTP | Manifest must declare exact allowed hostnames, such as `api.hypixel.net`. Requests to undeclared domains fail at runtime. |
| Local Chat Display | Showing client-side messages to the player requires no permission. |
| Outgoing Safe Chat | Scoped subpermissions per channel or safe command category, such as `chat.send.party`, `chat.send.guild`, or `chat.send.safe_commands` for navigation commands like `/warp` and `/joininstance`. Rate-limited by the host. |
| Outgoing High-Risk Chat | Unscoped outgoing chat or arbitrary commands require an explicit high-risk permission prompt with strict rate limits. Destructive account commands such as `/coopadd`, `/trade`, and `/coopkick` stay hard-blocked at the host level. |
| Clipboard | Explicit `clipboard.read` and `clipboard.write` permissions, separated so copy buttons do not grant clipboard snooping. |

### Vanilla-Only Legit Boundary

The SDK exposes read-only game state and client-side visual or UI hooks. It provides no API for crafting or modifying outgoing protocol packets, spoofing player rotations or movement, clicking container slots automatically, or injecting synthetic mouse and keyboard input. Any player action sent to Hypixel must correspond to real user input or an approved, rate-limited chat command.

## 9. Supply Chain, Distribution, and Local Development

### Git-Backed Provenance Registry

End users install modules strictly from open-source Git repositories indexed by the central convenience registry. Random binary JAR uploads are not accepted.

To prevent malicious repository owners from committing clean source code while injecting malware inside their own CI scripts, the registry enforces a verified build pipeline:

- Module repositories build releases by calling a platform-owned reusable CI workflow pinned to an official version tag.
- The build host emits a cryptographic OIDC provenance attestation, such as GitHub Artifact Attestations, binding the output archive hash to the exact Git repository, commit SHA, and platform builder workflow.
- The registry verifies the attestation and runs static bytecode verification before indexing the release.
- The client re-verifies the artifact signature, manifest permissions, and bytecode sandbox rules locally before loading.

### Local Development Mode

Developers test code locally without publishing to Git by attaching a local workspace folder or hot-reload daemon to the client.

Local dev mode keeps the bytecode sandbox and permission verifier active. When developer code calls a forbidden JDK API, tries to access a missing permission, or references Minecraft internals outside an alpha hook, the host blocks the call and logs an explicit diagnostic explaining why the code will fail outside dev mode. This catches sandbox errors immediately while preventing social-engineering attacks that trick players into running unsandboxed RATs through dev mode.

## 10. Manifest Schema Example

Each module ships a `module.toml` file at the root of its repository.

```toml
[module]
id = "acme-dungeons"
name = "Acme Dungeons"
version = "1.2.0"
sdk_version = "^1.0"
repository = "https://github.com/example/acme-dungeons"
license = "MIT"

[dependencies]
"community-dungeon-core" = "^2.1"

[exports]
packages = []

[permissions]
http_domains = ["api.hypixel.net"]
clipboard = ["write"]
chat = ["chat.send.party", "chat.send.safe_commands"]

[[features]]
id = "dungeon.map"
canonical = true
name = "Acme Dungeon Map"
description = "Smooth room map with secret and player markers."
hud_anchors = ["dungeon.map.main"]

[[features]]
id = "acme-dungeons.score_callout"
canonical = false
name = "300 Score Party Callout"
description = "Posts a party chat message when dungeon score hits 300."
required_permissions = ["chat.send.party"]
```

## 11. Prototyping Decisions to Finalize Next

Four implementation details remain open for the first prototype milestone:

- Choose the exact bytecode inspection and isolation stack, such as ASM-based verification paired with custom `ClassLoader` filtering.
- Define the exact 2D and 3D rendering backend abstraction over modern Minecraft's rendering pipeline for 26.3 and 26.4.
- Finalize the exact safe-command allowlist and destructive-command blocklist for tiered chat permissions.
- Specify the exact Gradle plugin and localhost wire protocol for one-command hot reload.
