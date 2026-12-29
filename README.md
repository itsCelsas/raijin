<p align="center">
  <img src="assets/logo-dark.png" alt="Raijin logo" width="680" />
</p>

# Raijin

Unified ClickGUI Hub for Fabric 26.3.

Raijin combines multiple installed SkyBlock mods into one cohesive dropdown-panel ClickGUI styled with Raijin's dark glass design system, FreeType Inter and GeistMono typography, 48-icon vector atlas, `Ctrl+K` command palette, and mouse-aware Keybind Capture Dialog.

## Supported Mods and Public API

- **Odin** (`odin`): Optional zero-hard-dependency adapter reading `ModuleManager`, all `impl/*` settings, dynamic `DropdownSetting` visibility, `HudManager`, and saving through `ModuleConfig.save()`.
- **NoammAddons** (`noammaddons`): Optional zero-hard-dependency adapter reading `FeatureManager`, all `config/types/*` settings (including range sliders, color codes, multi-checkboxes, sound pickers, and sections), `HudEditorScreen`, and saving through `ConfigManager.save()`.
- **Future Mods (`:api` / `dev.raijin.api`)**: Lightweight, zero-reflection Kotlin/Java API with Fabric `"raijin"` entrypoint discovery (`RaijinEntrypoint`) and programmatic `RaijinApi.registerMod(...)` / `raijinMod { ... }` DSL.

## In-Game Commands and Controls

- `Right Shift` or `/raijin` (`/rj`) opens the Unified ClickGUI.
- Subcommands: `/raijin [gui|mod <id>|keybinds|theme|reset|save|status|help]`.
- Drag panel headers to move, right-click panel headers to collapse, left-click features to toggle, right-click features to expand inline settings, middle-click features to bind keys, and press `Ctrl+K` for the global Command Palette.
