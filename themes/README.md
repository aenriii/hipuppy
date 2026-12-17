# hi puppy! Themepacks

Themepacks let you dress **hi puppy!** up however you like — soft pastels, moody midnight vibes, high-contrast cozy palettes, or your favorite accent color on top.

A themepack is a single JSON file validated against [`schema.json`](./schema.json) (`https://hipuppy.app/schema/themepack-v1.json`). It defines a named color palette, a list of accents the user can pick from, and semantic UI roles that map cleanly across Android, iOS, and web.

> **v1 note:** v1 apps ship the four official Catppuccin packs in [`packs/`](./packs/) built in (`catppuccin-latte`, `catppuccin-frappe`, `catppuccin-macchiato`, and `catppuccin-mocha`). Custom imports and the community themepack registry are coming in a later release!

---

## Fields

| Field | Type | Required | Description |
| --- | --- | --- | --- |
| `$schema` | string (URI) | Optional | Schema URL (`https://hipuppy.app/schema/themepack-v1.json`) for editor validation. |
| `format` | integer | Required | Schema format version. Must be `1`. |
| `id` | string | Required | Unique slug matching `^[a-z0-9][a-z0-9-]{1,47}$` (e.g. `catppuccin-mocha`). |
| `name` | string | Required | Display name shown in the theme picker (1–64 chars). |
| `author` | string | Required | Creator name or attribution (1–128 chars). |
| `license` | string | Required | SPDX identifier or short license name (e.g. `MIT`). |
| `homepage` | string (URI) | Optional | Link to the theme, repo, or creator site. |
| `version` | string | Required | Semantic version (SemVer 2.0.0, e.g. `1.0.0`). |
| `dark` | boolean | Required | `true` for dark themes, `false` for light themes (drives system chrome/status bar styling). |
| `palette` | object | Required | Map of color names (`^[a-z][a-z0-9_]{0,31}$`) to `#rrggbb` hex strings. |
| `accents` | string[] | Required | Ordered, unique list of palette names the user may pick as their accent. Every name must exist in `palette`. |
| `default_accent` | string | Required | Starting accent name; must appear in `accents` (and `palette`). |
| `roles` | object | Required | Map of all 40 semantic UI roles to color references (see below). |

---

## Color references

Every value inside `roles` is a **color reference** in one of four forms:

1. **Hex literal** — `"#rrggbb"` (6-digit sRGB hex, e.g. `"#000000"`).
2. **Palette name** — a key defined in `palette`, e.g. `"base"` or `"pink"`.
3. **User accent** — `"$accent"`, resolved at runtime to whichever color from `accents` the user chose (defaulting to `default_accent`).
4. **Linear sRGB mix** — `{"mix": [refA, refB, t]}`, blending `refA` toward `refB` in **linear sRGB** space where `t ∈ [0, 1]` is the weight of `refB` (`0` = all `refA`, `1` = all `refB`). Both `refA` and `refB` must be string references (hex, palette name, or `"$accent"`) — mixes cannot be nested.

```json
"primary": "$accent",
"primary_container": {"mix": ["base", "$accent", 0.3]}
```

---

## Roles

All 40 roles are required. On **Android**, standard roles map directly to Material 3 `ColorScheme` properties and app-specific roles (`success`, `warning`, `points`, `shadow`) live in the app's extended theme tokens. On **iOS**, roles map to SwiftUI semantic styles and custom `ThemeColors`. On **web**, each role is exposed as a CSS custom property (`--hp-<role>` with underscores replaced by hyphens, e.g. `--hp-surface-container`).

### Surfaces & neutrals

| Role | Android (Material 3) | iOS | Web |
| --- | --- | --- | --- |
| `background` | `background` | Root `NavigationStack` / window canvas | `body` page background |
| `on_background` | `onBackground` | Primary labels directly on root canvas | Default `body` text & icons |
| `surface` | `surface` | Default view & sheet backgrounds | Main content panels & page shells |
| `surface_dim` | `surfaceDim` | Recessed sections & inactive rails | Sidebar backdrop & dimmed panes |
| `surface_bright` | `surfaceBright` | Highlighted banners & elevated strips | Highlighted panels & callout bars |
| `surface_container_lowest` | `surfaceContainerLowest` | Inset wells & recessed list tracks | Deepest inset containers |
| `surface_container_low` | `surfaceContainerLow` | Grouped list backgrounds & bottom bars | Subtle card & sidebar backgrounds |
| `surface_container` | `surfaceContainer` | Task/rule cards & grouped cells | Standard cards & nav containers |
| `surface_container_high` | `surfaceContainerHigh` | Sheets, alerts, and popovers | Modals, dropdown menus, and popovers |
| `surface_container_highest` | `surfaceContainerHighest` | Text fields, segmented tracks, chips | Inputs, hover fills, and raised chips |
| `on_surface` | `onSurface` | Primary headings, body copy, and icons | Primary headings, body text, and icons |
| `on_surface_variant` | `onSurfaceVariant` | Secondary captions, timestamps, placeholders | Muted text, labels, and subtle icons |
| `outline` | `outline` | Input borders, outlined buttons, focus rings | Form borders, outlined buttons, focus outlines |
| `outline_variant` | `outlineVariant` | List separators & subtle card hairlines | Dividers, table rules, and subtle borders |
| `inverse_surface` | `inverseSurface` | Toast & tooltip pill backgrounds | Toast & tooltip backgrounds |
| `inverse_on_surface` | `inverseOnSurface` | Text & icons inside toasts/tooltips | Text & icons inside toasts/tooltips |
| `inverse_primary` | `inversePrimary` | Action buttons inside toasts/banners | Action links/buttons inside toasts |

### Accents & containers

| Role | Android (Material 3) | iOS | Web |
| --- | --- | --- | --- |
| `primary` | `primary` | Tint color, primary buttons, active tabs/toggles | Primary buttons, active nav, links, switches |
| `on_primary` | `onPrimary` | Labels & icons on filled primary controls | Text & icons on primary buttons/badges |
| `primary_container` | `primaryContainer` | Tinted buttons, FABs, selected filter pills | Soft accent pills, selected items, FAB fills |
| `on_primary_container` | `onPrimaryContainer` | Labels & icons inside `primary_container` | Text & icons inside `primary_container` |
| `secondary` | `secondary` | Secondary accents, playful tags, sub-controls | Secondary badges, accents, and tags |
| `on_secondary` | `onSecondary` | Labels & icons on solid `secondary` fills | Text & icons on solid `secondary` fills |
| `secondary_container` | `secondaryContainer` | Active nav pills & soft secondary chips | Soft secondary chips & highlighted tabs |
| `on_secondary_container` | `onSecondaryContainer` | Labels & icons inside `secondary_container` | Text & icons inside `secondary_container` |
| `tertiary` | `tertiary` | Buddy/partner indicators & contrastive accents | Partner/buddy accents & complementary tags |
| `on_tertiary` | `onTertiary` | Labels & icons on solid `tertiary` fills | Text & icons on solid `tertiary` fills |
| `tertiary_container` | `tertiaryContainer` | Soft callout cards & buddy badges | Soft callout boxes & complementary chips |
| `on_tertiary_container` | `onTertiaryContainer` | Labels & icons inside `tertiary_container` | Text & icons inside `tertiary_container` |

### Status, rewards & effects

| Role | Android (Material 3) | iOS | Web |
| --- | --- | --- | --- |
| `error` | `error` | Destructive buttons, missed tasks, form errors | Danger buttons, overdue badges, error text |
| `on_error` | `onError` | Labels & icons on solid `error` fills | Text & icons on danger buttons/badges |
| `error_container` | `errorContainer` | Soft inline error banners & delete alerts | Error alert boxes & destructive banners |
| `on_error_container` | `onErrorContainer` | Text & icons inside `error_container` | Text & icons inside `error_container` |
| `success` | Extended (`success`) | Completed check-ins & approval checkmarks | Done states, check-in badges, success icons |
| `on_success` | Extended (`onSuccess`) | Labels & icons on solid `success` fills | Text & icons on solid `success` fills |
| `warning` | Extended (`warning`) | Gentle nudges, due-soon timers, caution icons | Due-soon pills, nudge banners, caution icons |
| `on_warning` | Extended (`onWarning`) | Labels & icons on solid `warning` fills | Text & icons on solid `warning` fills |
| `points` | Extended (`points`) | Treat/star counters, reward points, streaks | Point badges, reward totals, streak counters |
| `scrim` | `scrim` | Dimmed modal/sheet backdrop (with alpha) | Modal/drawer overlay backdrop (with alpha) |
| `shadow` | Extended (`md.sys.color.shadow`) | SwiftUI `.shadow(color:)` tint | CSS `box-shadow` color tint |

---

## Tiny example pack

You don't need a huge palette to make a cute theme! Here's a minimal, schema-valid pack using just a handful of palette colors plus `mix` and `"$accent"`:

```json
{
  "$schema": "https://hipuppy.app/schema/themepack-v1.json",
  "format": 1,
  "id": "strawberry-milk",
  "name": "Strawberry Milk",
  "author": "puppy crew",
  "license": "CC0-1.0",
  "version": "1.0.0",
  "dark": false,
  "palette": {
    "cream": "#fff7f9",
    "blush": "#f7e6ec",
    "cocoa": "#4a3340",
    "berry": "#e06c9f",
    "mint": "#3fa37c",
    "honey": "#d99226",
    "cherry": "#d63b5c"
  },
  "accents": ["berry", "mint", "honey"],
  "default_accent": "berry",
  "roles": {
    "background": "cream",
    "on_background": "cocoa",
    "surface": "cream",
    "surface_dim": "blush",
    "surface_bright": "cream",
    "surface_container_lowest": "cream",
    "surface_container_low": "blush",
    "surface_container": {"mix": ["blush", "cocoa", 0.06]},
    "surface_container_high": {"mix": ["blush", "cocoa", 0.12]},
    "surface_container_highest": {"mix": ["blush", "cocoa", 0.18]},
    "on_surface": "cocoa",
    "on_surface_variant": {"mix": ["cocoa", "cream", 0.3]},
    "outline": {"mix": ["cocoa", "cream", 0.5]},
    "outline_variant": {"mix": ["cocoa", "cream", 0.78]},
    "inverse_surface": "cocoa",
    "inverse_on_surface": "cream",
    "inverse_primary": {"mix": ["$accent", "cream", 0.35]},
    "primary": "$accent",
    "on_primary": "cream",
    "primary_container": {"mix": ["cream", "$accent", 0.28]},
    "on_primary_container": "cocoa",
    "secondary": "berry",
    "on_secondary": "cream",
    "secondary_container": {"mix": ["cream", "berry", 0.28]},
    "on_secondary_container": "cocoa",
    "tertiary": "mint",
    "on_tertiary": "cream",
    "tertiary_container": {"mix": ["cream", "mint", 0.28]},
    "on_tertiary_container": "cocoa",
    "error": "cherry",
    "on_error": "cream",
    "error_container": {"mix": ["cream", "cherry", 0.28]},
    "on_error_container": "cocoa",
    "success": "mint",
    "on_success": "cream",
    "warning": "honey",
    "on_warning": "cream",
    "points": "honey",
    "scrim": "#000000",
    "shadow": "cocoa"
  }
}
```
