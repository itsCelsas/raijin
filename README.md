<p align="center">
  <img src="assets/logo-dark.png" alt="Strata logo" width="680" />
</p>

# Strata

One host. Sandboxed SkyBlock modules.

Strata is a Fabric modding platform for modern Hypixel SkyBlock. It runs Kotlin and Java modules inside bytecode-verified isolated classloaders with per-feature crash circuit breakers, localhost hot reload, feature-first provider switching, a unified ClickGUI and HUD editor, and Git-backed OIDC provenance verification.

## In-Game Commands and Keybinds

- `/strata` (or `/sbplatform`) opens the unified ClickGUI. Subcommands: `gui`, `hud`, `modules`, `dev`, `reload`.
- `Right Shift` opens the Strata ClickGUI.
- `Ctrl + R` hot-reloads the active local development module without restarting Minecraft.

## Brand Assets

- [assets/logo.svg](assets/logo.svg)
- [assets/icon.svg](assets/icon.svg)
- [assets/logo-dark.png](assets/logo-dark.png)
- [assets/logo-icon.png](assets/logo-icon.png)

## Documentation

- [Strata Platform Specification](docs/spec.md)
- ClickGUI UI Mockups:
  - [01 Feature Catalog ClickGUI](docs/ui/01-feature-catalog-clickgui.svg)
  - [02 Modules and Packs Browser](docs/ui/02-modules-browser-clickgui.svg)
  - [03 Unified HUD Editor Overlay](docs/ui/03-hud-editor-overlay.svg)
  - [04 Permission Prompt and Alpha Mixin Warning](docs/ui/04-permission-prompt-and-alpha-warning.svg)
  - [05 Dev Console and Crash Isolation](docs/ui/05-dev-console-crash-isolation.svg)
