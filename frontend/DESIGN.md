---
version: alpha
name: Flow-Cortex member
description: >-
  Light and dark design system for the Flow-Cortex member SPA, with a fixed light
  palette for the public auth screens. Shared tokens live in
  `packages/ui-kit/src/styles/tokens.css` (SSOT) and Tailwind v4 mappings in
  `packages/ui-kit/src/styles/tailwind.css`; `src/styles/tokens.css` imports the
  SSOT and adds Member-only `--auth-*` tokens. The colours below are the default
  light scheme; `:root[data-theme='dark']` overrides shared tokens in the SSOT,
  which wins on any conflict.
colors:
  paper: '#f7f8fa'
  paper-2: '#ffffff'
  paper-3: '#eef1f5'
  btn-bg: '#ffffff'
  btn-bg-hover: '#eef1f5'
  input-bg: '#ffffff'
  chrome-hover: '#eef1f5'
  chrome-active: '#cfeae6'
  chrome-border: '#e6e9ed'
  border-subtle: '#e6e9ed'
  card-edge: '#e6e9ed'
  ink: '#0c1620'
  ink-2: '#1c2530'
  ink-3: '#2b3641'
  ink-4: '#4a5762'
  ink-5: '#596672'
  nav-ink: '#2b3641'
  line: '#98a3ad'
  line-2: '#76838f'
  line-3: '#b6c0cb'
  line-soft: '#c4ccd5'
  card-border: '#98a3ad'
  input-border: '#5a6b78'
  input-border-hover: '#3a4a5b'
  edge: '#5a6b78'
  primary: '#066058'
  primary-foreground: '#ffffff'
  primary-hover: '#054842'
  primary-ink: '#066058'
  accent: '#066058'
  primary-soft: '#cfeae6'
  teal: '#066058'
  teal-bright: '#054842'
  teal-deep: '#04332f'
  tone-blue-text: '#1d4ed8'
  tone-blue-bg: '#e6efff'
  tone-cyan-text: '#0b6f7a'
  tone-cyan-bg: '#dff7fb'
  tone-violet-text: '#4f3bd6'
  tone-violet-bg: '#ece6ff'
  tone-amber-text: '#92580a'
  tone-amber-bg: '#fff3dd'
  tone-green-bg: '#d6f3df'
  tone-rose-text: '#b8264b'
  tone-rose-bg: '#fde0e6'
  red: '#b8264b'
  red-foreground: '#ffffff'
  red-hover: '#8f1c3b'
  red-soft: '#fde0e6'
  red-strong: '#d12d57'
  red-light: '#b8264b'
  warning: '#92580a'
  warning-soft: '#fff3dd'
  green: '#0a6b3e'
  green-soft: '#cdebd6'
  green-bright: '#0a6b3e'
  green-vivid: '#0a6b3e'
  shadow-color: '#0c1620'
  auth-ocean: '#0b57a6'
  auth-card: '#f1f6f8'
  auth-ink: '#061016'
  auth-ink-2: '#26343d'
  auth-ink-3: '#4d5f6b'
  auth-ink-4: '#5b6b76'
  auth-field: '#e9f0f3'
  auth-field-border: '#6b7b86'
  auth-accent: '#0b6a80'
  auth-google: '#0d1a24'
  auth-glass-dark: '#062b52'
  auth-on-ocean: '#ffffff'
  auth-line: '#d3dee4'
  auth-glow: '#066058'
  auth-progress-from: '#f4a04a'
  auth-progress-to: '#e25c3a'
  auth-progress-on: '#3a1503'
  auth-noel-night: '#0a2540'
  auth-noel-dusk: '#14606b'
  auth-noel-snow: '#d5e7f1'
  auth-noel-pine: '#1f7a4d'
  auth-noel-pine-deep: '#0f5135'
  auth-noel-pine-light: '#2f9a63'
  auth-noel-red: '#d0342c'
  auth-noel-red-deep: '#9c1f1b'
  auth-noel-gold: '#f2b632'
  auth-noel-gold-light: '#ffd976'
  auth-noel-lamp-green: '#2fae66'
  auth-noel-lamp-blue: '#3d8bff'
  auth-noel-wood: '#6b4226'
  auth-tet-red: '#b3202c'
  auth-tet-deep: '#7a0f1d'
  auth-tet-gold: '#f2b632'
  auth-tet-gold-light: '#ffd976'
  auth-tet-gold-deep: '#a86f0c'
  auth-tet-lantern: '#e5392f'
  auth-tet-dao: '#ff9ab5'
  auth-tet-dao-light: '#ffc4d4'
  auth-tet-dao-heart: '#c2185b'
  auth-tet-pine: '#1f7a4d'
  auth-tet-pine-light: '#2f9a63'
  auth-tet-wood: '#6b4226'
  nodi-body: '#35e5e0'
  nodi-ink: '#061016'
  nodi-cheek: '#5174ff'
  nodi-blush: '#ff8fa3'
  nodi-eye: '#ffffff'
  nodi-port: '#0b6a80'
  nodi-headset: '#ff7a59'
  nodi-earcup: '#ffb46b'
typography:
  sans:
    fontFamily: Google Sans Flex Variable
rounded:
  sm: 6px
  md: 10px
  lg: 12px
  xl: 16px
  full: 9999px
  auth-card: 20px
  auth-control: 6px
---

## Overview

The member app consumes shared design tokens from `packages/ui-kit/src/styles/tokens.css` (SSOT) via `src/styles/tokens.css`, which retains only Member-specific fixed-light `--auth-*` tokens. Light is the default (`:root`); dark applies when the root element carries `data-theme="dark"`, overriding shared colour tokens under the same name. The user picks a theme with the header toggle, which is stored on the device; with no stored choice the system preference decides. `public/theme-init.js` applies that choice before the app bundle loads, so the first paint is already in the right theme. The document advertises `color-scheme: light dark` and the active theme narrows it, so browser-drawn controls (file picker, progress bars) match. One accent family, teal (`primary`), carries links, eyebrows and the call to action; `accent` is an alias of `primary`, never a second accent. Chrome is flat: no gradient, glow, blur or glass outside the auth shell. The public auth screens are the exception: they use the fixed light auth palette (see Colors) whatever theme is chosen.

Styling and UI primitives share the `@flow-cortex/ui-kit` foundation: Tailwind CSS v4 (`tailwindcss` + `@tailwindcss/vite`) bridged via `packages/ui-kit/src/styles/tailwind.css` (`tailwindcss/theme.css` + `tailwindcss/utilities.css` without Preflight, `@theme inline` token mappings, and bare-element resets wrapped in `@layer base` so utility classes override element defaults without disturbing legacy feature CSS), `@base-ui/react` headless primitives, `class-variance-authority` (`cva`) + `clsx` + `tailwind-merge` (exposed as `cn()`), and `sonner` for toasts.

## Colors

- Text: `ink` for body, `ink-3` for secondary text, `ink-5` (`#596672` light / `#8a9cab` dark) for muted labels and pagination controls, and `primary-ink` (`#066058` light / `#5ef0e0` dark) for brand-tinted text. All hold at least 4.5:1 on their target surfaces (`paper`, `paper-2`, `paper-3`).
- Surface: `paper` (aliased as `bg`) is the page canvas (`#f7f8fa` light / `#0e1419` dark slate), `paper-2` and `card-surface` carry the sidebar, topbar, cards and popovers (`#ffffff` light / `#161d24` dark slate), `paper-3` is a sunken well, nested surface, pipeline node or disabled fill (`#eef1f5` light / `#1d2630` dark slate), and `input-bg` holds fields and raw output. Sidebar entries use `chrome-hover` on hover and `chrome-active` (with `primary` text) for the current entry; `ink` and `ink-3` hold 4.5:1 on both.
- Chrome and card edges: `chrome-border`, `card-edge` and `border-subtle` (`#e6e9ed` light / `#25303c` dark, decorative, no 3:1 floor); `line` keeps its value for dividers that carry meaning.
- Border: `line` for cards and dividers, `line-2` for button outlines, `input-border` for fields (3:1 on every surface a field sits on), `edge` (the same colour) for pipeline connectors and their port dots (3:1 on `paper-2` and `paper-3`).
- Status: each state pairs a foreground with its `-soft` background (`primary`, `warning`, `green`, `red`, `accent`); pending uses `ink-3` on `line`. Running is `primary` on `primary-soft`; `warning` means "Needs you" and nothing else.
- Links use `primary`; the header navigation uses `nav-ink` on `paper-2`.
- Translucent fills are `color-mix(in srgb, var(--token) N%, transparent)` over an opaque token (`primary`, `ink`, `red-strong`, `green-bright`), never an `rgba()` literal.
- Shadows: `shadow-sm`, `shadow` and `shadow-lg` are ink-tinted (black in dark), `scrim` (`color-mix(in srgb, var(--shadow-color) 50%, transparent)`) is the flat modal/drawer backdrop with zero blur, `focus-ring` is a 2px `primary` ring, and `shadow-ring-soft` is a 3px `primary-soft` halo for the avatar trigger hover state. A stylesheet takes every `box-shadow` from these tokens; raw shadow values live only in `tokens.css`.
- Primary & danger buttons: primary uses `primary` fill with `primary-foreground` text and `primary-hover` on hover and press; danger uses `red` fill with `red-foreground` (`#ffffff` light / `#2a0a10` dark) text and `red-hover` (`#8f1c3b` light / `#ffbcbc` dark) on hover and press; disabled is flat `paper-3` with `ink-4`; success is `green-soft` with `green` text.
- Workflow categories each pair a `tone-*-text` with its `tone-*-bg`.

### Auth palette

The public auth screens (sign in, register, confirm email, set password) are a fixed light brand surface: a frosted light card on an ocean banner. Their shell root sets `color-scheme: light` and ignores both the operating-system preference and the member's chosen theme; nothing outside that root changes, so signed-in screens keep the chosen theme. The VI | EN toggle sits in the shell's top bar, restyled with the auth tokens, with 44px controls.

The verify-phone page, which a signed-in member the server holds for an unverified number sees before any product page, uses the same card. It reuses the profile phone form, so its root remaps that form's app tokens (`ink`, `input-bg`, `primary`, `red`, `green` and the like) to the auth palette instead of adding colours; the form's own heading stays for screen readers only, and its title is 28px so the card fits a 1366×650 window.

The auth card fits the window by spacing alone. From 640px wide it is centred between equal gaps (`--auth-gap`), never offset, and the mascot rises no further than that gap. Two height steps shrink the `--auth-*` spacing and heading sizes set on `.auth-shell`: compact at 860px tall and below, tight at 700px and below; phones under 640px wide have one step at 780px. Register and any form with the Google button are taller and tighten from 1010px. Controls keep their size (44px or more) and labels and links stay 14px in every step. Content taller than the window scrolls the page: no inner scroller, no clipping, no `zoom` or scale. Sign-in without the Google button fits without scrolling at 1280×585 and 375×667.

| token               | value     | use                                                                |
| ------------------- | --------- | ------------------------------------------------------------------ |
| `auth-ocean`        | `#0b57a6` | banner base; `auth-on-ocean` text 7.17:1                           |
| `auth-card`         | `#f1f6f8` | card fill, never below 90% where text sits                         |
| `auth-ink`          | `#061016` | headings and body on the card (17.63:1)                            |
| `auth-ink-2`        | `#26343d` | field labels                                                       |
| `auth-ink-3`        | `#4d5f6b` | secondary text on the card (6.09:1)                                |
| `auth-ink-4`        | `#5b6b76` | placeholder on the field (4.78:1)                                  |
| `auth-field`        | `#e9f0f3` | field fill                                                         |
| `auth-field-border` | `#6b7b86` | field edge (3.79:1 on the field, 4.01:1 on the card)               |
| `auth-accent`       | `#0b6a80` | links and focus outline on the card (5.69:1)                       |
| `auth-google`       | `#0d1a24` | Google button fill; `auth-on-ocean` text 17.64:1                   |
| `auth-glass-dark`   | `#062b52` | banner chips at 45% over `auth-ocean`; `auth-on-ocean` text 9.88:1 |
| `auth-on-ocean`     | `#ffffff` | text on the banner, chips and the Google button                    |
| `auth-line`         | `#d3dee4` | decorative divider only, never a field edge                        |
| `nodi-body`         | `#35e5e0` | mascot body (non-text art, as are all `nodi-*`)                    |
| `nodi-ink`          | `#061016` | mascot outline and pupils                                          |
| `nodi-cheek`        | `#5174ff` | mascot cheek panel                                                 |
| `nodi-blush`        | `#ff8fa3` | mascot blush                                                       |
| `nodi-eye`          | `#ffffff` | mascot eye white                                                   |
| `nodi-port`         | `#0b6a80` | mascot port dots                                                   |

The call to action keeps the `auth-gradient-cta` gradient (`#2a4acc` to `#6f5cff`, fixed light in `src/styles/tokens.css`) with `auth-on-ocean` text; the shell's glow is `auth-glow`, and the promo pill and progress bar keep `auth-progress-from` to `auth-progress-to` with `auth-progress-on`. These are the only gradients in the member app. The promo card is light frosted glass, `auth-on-ocean` from 50% to 34% over the banner, with `auth-ink` text (5.73:1 at the 34% end over `auth-ocean`). Auth cards round to `auth-card` (20px), auth controls to `auth-control` (6px), and `.auth-card` sets an opaque `background-color: var(--auth-card)` fallback behind its gradient.

The auth card is frosted, but its gradient never drops below 90% `auth-card` anywhere from the brand row to the footnote: at 90% over `auth-ink`, taken as the worst-case backdrop, `auth-accent` holds 4.61:1 and `auth-ink-3` 4.94:1. The invalid field edge is `red-strong` at 55% over `auth-ink`, 5.60:1 on `auth-field` and 5.92:1 on `auth-card`.

### Seasonal looks

An administrator can dress every screen on the auth frame as `christmas` or `tet` for a period; `default` is the absence of one. A look replaces the banner image with drawn art (`src/features/auth/looks/`), gives the banner a built-in greeting in Vietnamese and English, decorates the card's edge and puts a hat on the card mascot. It never changes the form, and card and controls keep the default look's position and size at every window size.

- No offer: a seasonal text holds no price, percentage, credit amount or deadline, and the free-credit badge, the feature chips and the promo are not shown.
- Sign-in never depends on it: a failed, unknown or slow answer (over 3 s) and art that fails to load leave the default look, with no message. The look is read once per page load; a look remembered from the last visit, while its end is ahead, shows its stage colour from the first paint.
- Decoration is `aria-hidden`, takes no pointer events, never covers text or controls, and nothing moves under reduced motion. The wide layout hides falling things in the lane behind the greeting.
- The art's sky is an SVG gradient, inside the auth shell's gradient exception; the season's stylesheet uses none.

| tokens        | use                                                                                                             |
| ------------- | --------------------------------------------------------------------------------------------------------------- |
| `auth-noel-*` | `night` to `dusk` sky (`auth-on-ocean` text at least 7:1), snow, pine, red, gold, lamps, wood                   |
| `auth-tet-*`  | `deep` to `red` sky (`auth-on-ocean` and `gold-light` text at least 4.5:1), gold, lantern, blossoms, pine, wood |

## Typography

One family, `--font-sans`: Google Sans Flex Variable, self-hosted from `@fontsource-variable/google-sans-flex` (latin, latin-ext and vietnamese subsets) and imported once in `main.tsx`, falling back to Inter, then the system sans-serif. Every screen, signed-in and auth, uses it; controls inherit it.

The signed-in scale is driven by `--fs-xs` (12px), `--fs-sm` (14px), `--fs-md` / `--text-body` (15px, the `body` size), `--text-card-title` (16px, weight 600), `--fs-lg` / `--text-section` (18px, weight 600), `--fs-xl` (24px) and `--fs-2xl` (28px). Form inputs use `--fs-input` (`--fs-md` on desktop, scaling to `--fs-base` / 16px on `(any-pointer: coarse)` or below 1024px to prevent iOS Safari auto-zoom). Page titles are 24–28px/700 with `-0.02em` tracking; section heads take `-0.01em` tracking. Counts, credits, durations and step numbers use `font-variant-numeric: tabular-nums`.

## States

Every signed-in page shows the same three states for its primary data, built from `Skeleton`, `StatusBlock` and `BusyRegion`. Loading is card or row placeholders inside a `role="status"` region with `aria-busy="true"` and the loading string as visually hidden text. A failed read is the inline `red-soft` error block with a retry that refetches the failed query. An empty or no-match list is one explaining line plus one action when an action can resolve it (Clear filters, Read the guide); system-generated lists such as Drive suggestions have no action. The session check before the shell is the one exception: a flat centred status on the page colour.

## Layout

Pages stay free of horizontal scroll at 375, 768 and 1280px. Vertical and horizontal rhythm follows the `--sp-1..7` scale (4, 8, 12, 16, 24, 32, 48px). Controls (inputs, the search field, buttons, icon buttons and topbar pills) are `control-h` tall (36px on desktop; compact buttons use `control-h-sm` at 32px), and both scale to `hit-min` (44px) alongside `--fs-input` (`--fs-base`, 16px) on `(any-pointer: coarse)` or below 1024px. Sidebar entries stay `hit-min` everywhere, collapsing cleanly into centered 44×44px buttons in the 72px rail without vertical shift. Adjacent controls keep at least 8px apart.

## Z-Index Scale

Overlay and shell layers consume the 9-level `--z-*` scale declared in `packages/ui-kit/src/styles/tokens.css` rather than numeric literals. `.network-status` offsets below `--topbar-h` (`top: calc(var(--topbar-h) + 0.75rem)`) so mobile topbar actions remain reachable.

| token           | value | layer                                                                        |
| --------------- | ----- | ---------------------------------------------------------------------------- |
| `--z-sticky`    | `100` | sticky table headers and section bars                                        |
| `--z-header`    | `300` | `.topbar`, sticky app header                                                 |
| `--z-launcher`  | `400` | `.support-launcher-wrap` floating Help Center button                         |
| `--z-sidebar`   | `450` | `.sidebar` pinned/rail navigation                                            |
| `--z-drawer`    | `550` | `.run-tray__panel`, `.support-panel`, slide-over drawers                     |
| `--z-modal`     | `600` | modal dialogs and onboarding overlays                                        |
| `--z-popover`   | `700` | `.cortex-user-menu__panel`, `.notification-bell__panel`, `.sidebar-nav__tip` |
| `--z-toast`     | `800` | `.app-toast`, Sonner toaster, `.network-status`                              |
| `--z-skip-link` | `900` | `.skip-link` keyboard skip navigation                                        |

## Shapes

`sm` (6px) for small blocks, `md` (10px) for fields and buttons, `lg` (12px) for cards and pipeline nodes, `xl` (16px) for popovers and large panels, `full` / `pill` (9999px) for badges and pills.

## Motion

Personality: corporate, calm and exact. One curve, `ease-standard`, and three durations: `dur-quick` (120ms) for hover and press, `dur-standard` (220ms) for settling, the detail panel entrance and the route cross-fade, `dur-slow` (360ms) for the error shake. The two endless loops are the only exceptions to the curve and the durations: the running ring (1.6s) and the connector segment (1.4s), both `ease-in-out`. Only `transform`, `opacity` and the workflow card's `border-color` are animated or transitioned; nothing else animates colour, shadow, size or position offsets.

- Buttons and action links shrink to 0.98 while pressed; a disabled button does not. Keyboard focus draws a 2px `primary` outline offset by 2px, with no animation.
- A running step shows a ring that pulses in `opacity` and `scale`; the connector into it carries a short bright segment travelling along the line. The detail panel enters with `opacity` and an 8px rise when the selected step changes.
- A form error shakes once, 6px each way.
- Starting a run cross-fades the page where the browser supports view transitions and navigates at once elsewhere.
- Switching themes expands the new theme in a 500ms circular view transition from the toggle button where supported, and switches at once elsewhere or under reduced motion.
- Reduced motion removes every transition and animation above. Colour, icon, word, selected border and focus outline stay.

## Components

- Field: `input-bg` fill, `input-border` edge, `ink` text, `ink-3` placeholder.
- Button: `btn-bg` fill, `line-2` outline, text inherits; secondary buttons use `btn-bg` with `line-2` edge, ghost buttons stay transparent over `border-subtle`, and the primary button is solid `primary` with `primary-foreground` text, no gradient.
- Badge: foreground on its `-soft` partner, fully rounded.
- Pipeline: a `paper-2` frame holding `paper-3` nodes joined by connectors; a node has a 4px left bar in its status colour, and the selected node is outlined in `primary`. Connectors are `green` when done, `primary` when active, `edge` (dashed when broken) otherwise.
- Card: `paper-2` fill, `card-edge` edge, `shadow-sm`.
- Icons & Nodi mascot: UI icons use Phosphor (`@phosphor-icons/react/dist/csr/*`, one regular weight family; `ThemeToggle` keeps its own sun and moon glyphs as the one exception). Nodi appears across four consistent artwork surfaces — `NodiMark` (sidebar/header brand mark), `NodiAvatar` (idle/thinking/happy/error states for chat and empty states), `NodiPeek` (5 auth poses) and `HeadsetMascot` (Help Center launcher) — sharing the rounded cyan/teal dome, wavy tail, node antenna and `nodi-*` tokens.
- Finished run page: the result comes first, with its download on the first screen; the steps, "Retry run" and the inputs follow it. A finished dub with a video folds those three under a closed "Run details" disclosure. A run still going, stopped or failed keeps its inputs above the steps. Uploaded inputs are a closed one-line disclosure that names the file, and "Stop workflow" or "Retry run" sits in the page heading while the run is not completed.
- Workflow page: the start card (`paper-2`, `chrome-border`, `lg` radius) holds a refusal, the form, the estimated cost and the balance, and comes first in the page; from 1024px the step timeline stands to its right and stays in view while the page scrolls. Below them three tabs hold the secondary panels: overview and reviews, automation and batches (only for a text start), versions and data; a tab loads when it is first opened and keeps what was typed in it. An ad video keeps its flat layout without tabs. Optional sales details of a dub stay folded, and open when one of them is refused.
- Run result summary (Runs page row): up to three `run-thumb-size` (28px) squares, `sm` radius, `card-edge` edge on `paper-3` (the placeholder while an image loads), beside the run name from 768px and under it below, then "N files" in `ink-3`; "Saving files…" replaces both while registration is pending. The thumbnails and the text are not interactive, so they have no hover, focus or active state. Nothing shows while the summary loads or after it fails.

### Shared primitives (`@flow-cortex/ui-kit`)

All 12 flat-chrome, token-driven primitives are exported from `@flow-cortex/ui-kit` with zero router, i18n, or icon-pack dependencies (all user-facing copy and custom icons are passed via props):

- `Button` (`buttonVariants`): `@base-ui/react/button` wrapper with `primary | secondary | ghost | danger` variants, `sm | md | lg | icon` sizes (`--control-h-sm` / `--control-h` / `--hit-min`), width-preserving `loading` (`aria-busy="true"`, focus retained, click blocked), flat disabled fill, and polymorphic `render` prop.
- `Input` / `Textarea`: linked `label`, `hint`, and `error` (`aria-invalid="true"`, `role="alert"`, `aria-describedby`, `red-strong` border), optional `prefixIcon` / `suffixSlot`, `tabular-nums` character counter, and `--fs-input`.
- `Select` / `Combobox`: `@base-ui/react/select` and `@base-ui/react/combobox` wrappers (single, searchable, and multi-select with chips), portaled popup at `--z-popover`, full keyboard navigation, and caller-supplied `emptyLabel`.
- `Dialog` / `Drawer`: `@base-ui/react/dialog` overlays over flat `bg-scrim` (zero blur) at `--z-modal` (`sm` 440px / `md` 560px / `lg` 720px) and `--z-drawer` (`sm` 420px / `md` 560px / `lg` 680px), sticky header/footer framing a `min-h-0 overflow-y-auto` body, `busy` dismiss guard, and focus restoration.
- `Tabs`: `@base-ui/react/tabs` (`Tabs`, `TabsRoot`, `TabsList`, `TabsTab`, `TabsPanel`) with `underline | pill | segmented` variants, roving tabindex keyboard navigation, and wrapping `tablist`.
- `DataTable`: semantic `<table>` with sticky `--z-sticky` `thead`, `dense` mode, `mono` (`tabular-nums`), `clip`, responsive `hideBelow`, pinned right column, integrated `SkeletonTableRow` / `EmptyState` / `ErrorState`, and `<768px` stacked labelled cards.
- `Badge` / `StatusPill` (`badgeVariants`): `neutral | primary | ok | warn | err | info` tones pairing semantic foregrounds with `-soft` surfaces and optional dot/icon alongside visible text.
- `Toast`: `Toaster` and typed `toast.info` / `ok` / `warn` / `err` / `dismiss` helpers backed by `sonner`, capped at `visibleToasts={3}` at `--z-toast` with tokenized surfaces.
- `EmptyState` / `ErrorState`: neutral `paper-2` empty view (optional illustration + at most one action) versus `red-soft` / `red` `role="alert"` error view with optional retry button.
- `Skeleton`: `Skeleton`, `SkeletonLine`, `SkeletonCard`, `SkeletonTableRow`, and `SkeletonControl` wrapping `role="status"` + `aria-busy="true"` with `motion-reduce:animate-none`.
- `PageHeader`: optional labelled breadcrumb `<nav>`, single `h1`, `max-w-[60ch]` description, status chip strip, and wrapping action cluster.
- `SplitPane`: 2 or 3 independently scrollable (`min-h-0 min-w-0`) panes with drag + keyboard `role="separator"`, collapsible side panes, and `<1024px` tabs/stacked fallback.

Legacy `ConfirmDialog` remains exported from `@flow-cortex/ui-kit` until UI-2..UI-8 migration completes.

### Password re-check and API tokens

- Step-up dialog: a native modal `dialog`, `min(26rem, 100vw − 2rem)` wide, `paper-3` fill, `line` edge, `md` radius, `shadow`, over a `shadow-color` backdrop; it enters with `opacity` and an 8px rise over `dur-standard`. Focus starts on the password field, Escape or Cancel closes it and focus returns to the opener. A wrong password shows a `red` message, clears the field and refocuses it. Below 480px the buttons stack full width.
- API tokens section (profile, admins only): a title and `ink-3` hint, a create form (name field, lifetime select 30/90/180/365 days), then rows separated by `line-soft` rules. A row wraps a long name, shows `ink-3` dates beneath it and a `red` on `red-soft` expired badge when expired. Revoke opens an inline confirmation naming the token, with focus on "Keep token".
- Reveal: a `paper-3` panel with a read-only token field, a copy button announced by a polite `green` status line, and the one-time warning in `ink-2`; closing it drops the token from the page.

### App consent (`/oauth/authorize`)

- Sits in the auth card with the auth palette: title, an `auth-ink-3` intro, a facts block on `auth-field` with an `auth-line` edge (App, Sends you back to, Signed in as; `auth-ink-3` labels, `auth-ink` values that wrap anywhere), then two `auth-ink-3` notes: the app chose its own name, and what Allow grants. The app name and host come from the server's check, never from the link.
- Buttons are 44px (`target-min`): Deny is the secondary button, Allow the call-to-action. Below 768px they stack full width with Allow on top; from 768px they sit side by side at equal width. A secondary button's hover colours its edge and text `auth-accent`.
- States: checking is an `auth-status` line; an invalid link, an unavailable service and a failed check are `auth-alert` messages (a failed check adds "Try again"), with no button that leaves; an account that may not consent sees the message and Deny only; a refused grant shows its `auth-alert` above the buttons with Allow enabled again; a faulty request shows an `auth-alert` and a secondary "Go back to <host>" button, never an automatic redirect (anyone can register a redirect URI); Deny sends the browser back to the client with an `auth-status` line. Allow opens the step-up dialog and stays disabled while the grant runs.

### Help Center

- Launcher: a 56px button fixed bottom-right (20px from the edges, safe-area aware), `paper-2` fill, `chrome-border` outline, fully rounded, `shadow`. It holds the headset mascot, painted only from the `nodi-*` tokens (`nodi-headset` and `nodi-earcup` belong to the launcher alone); from 640px up the label "Trợ giúp" shows beside it in `ink`. Its accessible name is "Trợ giúp" at every width, and it reports `aria-expanded`.
- Clearance: while the widget is on, pages outside `.app-shell` gain `support-launcher-clearance` (88px) of bottom padding on `body`; inside `.app-shell` the clearance moves onto the footer, so the launcher never covers a footer control and the sticky sidebar stays pinned on bottom scroll. The chat page has no footer: its pane keeps the clearance, except from 1440px with the rail, where the centred composer ends left of the launcher.
- Panel: a `role="dialog"` labelled "Trung tâm trợ giúp", 400 × min(640px, 100svh − 96px), sitting above the launcher; `paper` body, `paper-2` header and tab bar with `border-subtle` dividers, `xl` radius, `shadow-lg`. It enters with `opacity` and an 8px rise over `dur-standard`. Below 640px it fills the screen with no radius and a 44px close button. Escape or the close button closes it and returns focus to the launcher.
- Tabs: a `role="tablist"` with a roving tabindex; arrow keys, Home and End move and select. A guest sees Trang chủ and Trợ lý; a member also sees Hướng dẫn and Yêu cầu. Tabs are `control-h` pills in `ink-3`; the selected one takes `primary` on `primary-soft`.
- Lists (Bắt đầu articles, suggested questions, guide groups, search results): full-width 44px rows in the button style, section titles in small uppercase `ink-3`.
- States: loading is an `ink-3` status line; a failed read shows a `red` message with "Thử lại"; empty and no-match states offer "Hỏi trợ lý"; an article that is no longer published says so and leads back to Hướng dẫn (Trang chủ for a guest).
- Article: a "Quay lại" link-style button (focused while the article loads), the title (focused when it loads) and the Markdown body in `ink-2`, with code on `input-bg`. Raw HTML shows as text and an image as its alt text; only http(s), mailto and app-relative links are links (`//host` is not), and external ones open in a new tab. An unpublished article is announced as a status and focuses its way back.
- Small screens: below 640px the open panel is modal (`aria-modal="true"`) and everything outside it is `inert`; the desktop panel stays non-modal. Escape closes the panel only when pressed inside it.
- Trợ lý: an `ink-3` intro, then a `role="log"` (`aria-live="polite"`, focusable) of messages. A member's question is a `primary-soft` bubble with a `border-subtle` edge (`16px 16px 4px 16px`); an answer is Markdown with its sources as fully rounded `btn-bg` chips, and under every member answer a `primary` link-style "Vẫn chưa giải quyết? Gửi yêu cầu hỗ trợ" that opens the request form prefilled with the question and linked to the conversation. "Trợ lý đang trả lời…" is a `role="status"` line; errors are `role="alert"` with "Thử lại". The question box is a field with an `ink-3` counter ("n/1000") that turns `red` over the limit.
- Yêu cầu: the member's requests as list rows, newest activity first, each with a status chip (foreground on its `-soft` partner: Mới `accent`, Đang xử lý `primary`, Chờ bạn phản hồi `warning`, Đã giải quyết `green`, Đã đóng `ink-3` on `line`). A thread shows member messages on `input-bg` and team messages on `paper`. An unread admin reply puts an 8px `red` dot on the launcher, the Yêu cầu tab and the request row, with "Có phản hồi mới" in their accessible names.

### Legal pages

- Frame: `/legal` and its subpages are public and sit outside the signed-in shell, in the member's chosen theme. A `paper-2` header holds the brand link, the VI | EN toggle and the theme toggle; below it a page of at most 72rem. From 1024px the legal index is a sticky 17rem side rail (`paper-2`, `card-edge`, `lg` radius) beside a text column of at most 48rem; below 1024px it stacks above the text. Index links are `hit-min` tall, `ink-3` on `paper-2`, `ink` on `chrome-hover`, and the current document is `primary` on `chrome-active` with `aria-current`.
- Document: an `h1` in `ink`, a definition list of version, effective date and publication date (`ink-3` terms, `ink` values) over a `line-soft` rule, a visually hidden `h2`, then the Markdown body in `ink-2` at 1rem/1.7 with its headings from `h3`. Long words and URLs wrap; a code block or table scrolls inside its own box, never the page. Raw HTML shows as text and an image as its alt text.
- Earlier versions: publication times as 44px rows (`primary` text, `card-edge` edge, `paper-3` on hover), newest first, 20 per page with Previous and Next buttons. An earlier version opens under a `paper-3` notice with a `line` edge naming its publication date and linking to the current text; the notice never uses `warning`.
- States: loading is placeholder rows inside a `role="status"` region; a failed read is the shared error block with "Try again"; an unknown, unpublished or malformed address says the document (or version) is not available in a `paper-2` status box, with the navigation still shown.
- Footer menu: the member footer shows one "Legal" disclosure button in its row, `control-h` tall like the GitHub link, so the footer keeps its height. Its panel opens upward, out of flow, `paper-2` with a `chrome-border` edge, `lg` radius and `shadow-lg`, at most 22rem wide and 60% of the viewport tall, and closes on Escape (focus back on the button), an outside press or a followed link. The button is absent while the index loads, when it is empty and when its request fails.

### Drive (shared parts)

- Button: the `btn-bg` button on `md` radius; primary is `primary` fill, danger is `red` on `red-soft`. Disabled is flat `paper-3` with `ink-4`; pressed shrinks to 0.98 except when disabled or under reduced motion.
- Dialogs (confirm, preview): native modal `dialog`, `paper-3` fill, `line` edge, `md` radius, `shadow`, up to `min(40rem, 100vw − 2rem)` wide (confirm `min(28rem, …)`) and `min(80svh, 45rem)` tall, scrolling inside. Focus starts on the safe choice (Cancel, Close), Escape cancels and focus returns to the opener; both buttons hold while the action runs. Below 480px the buttons stack.
- Media: an image, video or audio player from a signed link; a link that cannot load shows a dashed `line-2` "not available" panel on `paper-3` in `ink-3`.
- Pagination: previous, numbered and next buttons (current page `primary-soft` with a `primary` edge, `aria-current="page"`), the first, last and current pages with its neighbours, `…` for longer gaps, and an optional page-size select as a field.
- Migration notice: a `primary-soft` bar with `card-edge`, `lg` radius, a title, one sentence and a "Got it" button; announced as a status.

### Drive (items and suggestions)

- Sub-tabs: Text, Image, Video, Audio as wrapping buttons (selected `primary-soft` with a `primary` edge, roving focus, arrow keys, Home and End), with the add button as a `primary` button at the end of the row.
- Cards: `paper-2` fill, `card-edge` edge, `shadow-sm`, `lg` radius, in a grid of `repeat(auto-fill, minmax(min(100%, 15rem), 1fr))`; name in `ink`, text start in `ink-2` clamped to four lines, role, source, date and size in `ink-3`; Open, Edit and Delete (danger) buttons at the foot. A kept suggestion's button reads "Kept" and holds.
- Forms and dialogs: native modal on `paper-3`; fields are `input-bg` with an `input-border` edge, `red` edge and message when refused; the text counter is `ink-3` and turns `red` over the limit; refusals with no field of their own show as one `red` on `red-soft` message above the buttons. An upload shows "Sending n%" with a determinate progress, then "Saving to Drive…" with an indeterminate one while Cancel holds.
- Controls keep `control-h`, and `hit-min` on coarse pointers or below 1024px.

### Workflow builder

- Layout: `/workflows/:id/edit` is one column up to 767px (the step panel opens below the list) and two equal columns from 768px (list and panel side by side); the page is capped at `content-max` and never scrolls sideways. The list and the panel are `paper-2` blocks with a `card-edge` edge and `md` radius.
- Toolbar: under the heading one wrapping row holds the version status, the cost per run, the input form, Save version and Publish; readiness has its own line below, because its faults are a list. The head of the step list holds the view switch, Undo, Redo, Keyboard shortcuts and Add step on one wrapping row, so the diagram starts as high as it can.
- Step rows: `paper-3` fill, `line` edge, `md` radius, in an ordered list; order in `ink-3` with tabular figures, name in `ink` semibold, type label in `ink-3`; the selected row has a `primary` edge and `aria-current`. A remote step carries a bordered "Remote" text mark (`line-2` edge, `ink-2`), so it is never told apart by colour alone.
- Row buttons: Move up, Move down, Edit and Delete keep the global 44px target; a move at an end uses `aria-disabled` (flat `paper-3`, `ink-4`) so focus stays on the button that was just used.
- Dialogs (new workflow, add step): native modal on `paper-3` with a `line` edge, `md` radius and `shadow`, `min(28rem, 100vw − 2rem)` wide, the palette `min(40rem, …)`; focus starts on the name or search field and returns to the opener. The delete confirmations reuse the Drive confirm dialog.
- Palette: step types as wrapping buttons grouped under Basic, Media, AI and Review headings; the count of listed types is a polite status line in `ink-3`; while the capabilities load a Skeleton stands in for the list.
- Fields and refusals: inputs are `input-bg` with an `input-border` edge and a `red` edge when `aria-invalid`; a refusal is a `red` line linked by `aria-describedby`, with the server's own sentence below it in `ink-2`. The raw settings field is monospace, resizes vertically only and keeps the typed text when it is not valid.
- States: default, hover, `focus-visible` (`primary` 2px outline), disabled or `aria-disabled`, busy (`aria-busy`, the label changes to the progressive form) and error are covered for every control; moves, deletes and refusals are announced in a polite live region.

### Workflow builder publish

- Visibility choice: a bordered group (`card-edge` edge, `md` radius) of three radios, Private, Unlisted and Public, each row at least the 44px target with its effect line in `ink-3`; the effect is text, never colour alone.
- Link expiry: a `datetime-local` field on `input-bg` with an `input-border` edge, shown only for Unlisted; a refusal turns the edge `red` and adds a `red` line linked by `aria-describedby`.
- Outcome: the Apply button shows the progressive label and `aria-busy` while sending; the result is a polite status line in `ink-2`.
- Readiness: a line in `ink-2` under the toolbar, "Ready to run" or "N things to fix" with one row per fault (step order and name, the server's sentence, a "Go to step" button); a count change is spoken in a polite live region. Loading is a Skeleton row in a busy region, a failed read an error StatusBlock with Retry.
- Publish: Publish and Unpublish are plain buttons; when not ready Publish is `aria-disabled` and its reason ("N things to fix first" or "Readiness unknown") sits beside it in `ink-2`, linked by `aria-describedby`. The dialog is the shared `wb-dialog` shell with the visibility, the cost line when there is one, Cancel and the confirm button.
- Unavailable step type: a type the server cannot run now stays in the palette with `aria-disabled` and a line in `ink-2` below its name, never hidden and never told by colour alone.

### Workflow builder canvas

- View switch: two buttons, List and Canvas, with `aria-pressed`; the pressed one takes a `primary` edge and `primary-soft` fill. Canvas is the default from 768px, List below; in Canvas the list folds into a `details` row under the diagram.
- Stage: `paper-2` fill, `line` edge, `lg` radius, `max(24rem, 60dvh)` high, dot background in `line`; React Flow variables are pointed at tokens, so both themes follow. Nodes sit on one row at the pitch and width of the run canvas and are never saved.
- Node: a button on `paper-3` with a `line` edge, a 4px `line-2` start edge and `lg` radius; order in `ink-3`, name in `ink` semibold, type label in `ink-3`, a bordered "Remote" text mark for remote steps. Selected: `primary` edge and the `focus-ring` shadow. Focus-visible: 2px `primary` outline.
- Problem badge: `red` on `red-soft` with a `red` edge, a warning icon and the count; the kind of each problem is visually hidden text, so a badge never relies on colour.
- Edges, told apart by pattern and label, never colour alone: next step solid, "reads" dashed, "output" dotted, all in `edge` (3:1 against `paper-2`); non-adjacent and read edges arc over the row, and the label sits on the arc in `ink-2` with a `paper-2` halo. The legend under the diagram repeats the three patterns with their names.
- Handles: the hit area is the 44px `target-min` square straddling the node edge; the visible dot is 12px, `paper-2` with a `line-2` edge that turns `primary` on hover. Zoom, fit and the Reads from choices keep the 44px target on every width.
- Motion: only `transform` and `opacity` change. Nodes slide back to their place over `dur-quick`; under `prefers-reduced-motion: reduce` transitions are off and Fit and zoom use duration 0.
- Summary: "N problems in M steps" in `red` above the diagram with a link to the first affected node, in a polite live region; when the last problem goes the line empties and a hidden status says "No problems".
- Insert: each node carries a "Insert step here" icon button in the gap after it, a 44px `target-min` square on `paper-3` with a `line` edge and `md` radius, its edge turning `primary` on hover; it is outside the Tab order (a node takes `A` instead) and its accessible name says which step it follows.

### Workflow builder tools

- History row: Undo, Redo and Keyboard shortcuts are plain buttons in a labelled group after the view switch; Undo and Redo use `aria-disabled` (`ink-4`, not-allowed cursor) when there is nothing to replay, so focus stays on the button just used. Each replay is announced in the polite status line ("Undone: ...").
- Shortcuts dialog: a native modal in the same `wb-dialog` shell, a description list with each key combination in a `kbd` and its action beside it, rows separated by a `line` rule; focus starts on Close and returns to the opener.
- Duplicate: a "Copy" text button beside Edit and Delete on each row, a "Duplicate step" button in the panel header and the `D` key; the copy is selected and announced in the polite status line.
- Save status: one line in `ink` at the start of the step panel's action row, a polite live region that reads the saved, saving, unsaved, not-saved-fix-the-field or could-not-save state in words; a failed save adds a Retry button beside it and the typed text stays. State is never carried by colour alone.

### Sections

- Menu: the sidebar holds at most seven entries: Home, Explore, Chat, My space, Community, Settings and Docs. A new member page joins a section instead of adding an entry; every page keeps its own address, and the entry stays current on all addresses below its pages.
- My space: Workflows, Assets, Entities, Drive, Runs and Trash share a `page-tabs` row above the page heading, which wraps on a phone and stays when a page fails; a tab carries the name of the page it opens. Detail pages show their breadcrumb instead of the tabs.
- Settings: Profile, Integrations, Billing, Notifications and Wording memory share a menu: a `page-tabs` row above the page, and from 1760px, where four plan cards still fit beside it, a 12rem column at its left whose current entry is `primary` on `primary-soft`. Its pages keep their own widths but share one left edge.
### Chat

- The chat page fills the window under the topbar: the list and the thread scroll on their own, the page does not, and no footer follows. The app menu starts as the rail on every chat page; opening it there does not change the stored choice.
- The composer is one box: its border and `focus-ring` belong to the box, never to the text area inside it. An icon in a button keeps a gap from its label.

### Home

- Hero: centred layout with `NodiAvatar`, personalized greeting (`33px` from 768px, `24px` below), lede, and a `795px` central stage. When `chat` is enabled, a flat segmented `Agents | Tools` pill switch (`primary` sliding fill, `transform` only) toggles between the embedded chat `Composer` (creates a conversation and navigates to `/chat/:id`) and the `Tools` panel (`paper-2`, `card-edge`, roving-tabindex category tabs, 2-column tool grid); when `chat` is off, the `Tools` panel renders directly with the primary `/workflows` CTA.
- Decorative node backdrop: on viewports `>= 1024px` with enough side margin around the `795px` stage, two draggable workflow node clusters flank the stage with SVG bezier links in `edge`; marked `aria-hidden="true"` with no focusable controls and hidden below `1024px`.
- Curated column (`1115px` centred): compact horizontal "Needs your attention" bar (`complementary` landmark), 2-column 16:9 Showcase tiles (`paper-2` badge and `92% paper-2` hover/focus overlay preserving >= 4.5:1 contrast in Light and Dark without gradients or blur), Featured workflows grid (`24px` heading, `Featured / Recently used / Saved` tabs), and Continue recent work grid.
- Tab Nổi bật ưu tiên CV Checker và các workflow có ảnh bìa. CV Checker vẫn hiển thị khi danh sách workflow tải thành công nhưng rỗng. [Kiểm thử nhãn Nổi bật](src/app/home/HomePage.test.tsx#L156) · [Kiểm thử danh sách rỗng](src/app/home/HomePage.test.tsx#L262)
- Các mục dùng dữ liệu lượt chạy có trạng thái tải và lỗi kèm nút thử lại. Chỉ hiện thông báo rỗng sau khi tải thành công. Thẻ lượt chạy hiển thị trạng thái từ API tray. [Kiểm thử HomePage](src/app/home/HomePage.test.tsx#L278)

### Explore

- Page: as wide as `--content-max` and centred, like the Workflows list. Tabs are a row of buttons on a `card-edge` rule, the selected one with a `primary` underline and `ink` text; a count sits beside each label in a `paper-3` pill.
- Toolbar: a `paper-2` bar with a `card-edge` edge and `md` radius holding the search field and the order select. The search field grows from a 240px basis (the Workflows list toolbar's value) and wraps above the select on a narrow screen.
- Chips: one row by what a member wants to make (All, Video, Audio, Documents, Text), one pressed at a time, never the names of steps; a job no published workflow does is left out. `control-h` tall, fully rounded, `card-edge` edge; pressed is a `primary` fill with `primary-foreground` text.
- For you: the row shows only when it has three cards to fill it.
- Cards: `paper-2` fill, `card-edge` edge, `shadow-sm`, `lg` radius, in a grid of `repeat(auto-fill, minmax(min(100%, 280px), 1fr))`, so a narrow screen stacks them. A focused card takes `focus-ring`.

### Integrations

- Page: as wide as `--content-max` and centred. A toolbar like Explore's (search field and `All`, `Connected`, `Not connected` chips) sits above a grid of `repeat(auto-fill, minmax(min(100%, 17rem), 1fr))`, one column below 640px.
- Card: `paper-2` fill, `card-edge` edge, `shadow-sm`, `lg` radius; a 40px `paper-3` logo tile, the name in `ink`, a state badge, an `ink-3` description, the account in `ink-2`, then the actions. Coming soon is `paper-3` with `ink-3` text and no button. Its state badge supplies the card's accessible description.
- State badges are fully rounded: Connected `green` on `green-soft`; Needs reconnect and Turned off `warning` on `warning-soft`; Not connected and Coming soon `ink-3` on `paper-3`. A turned-off card offers Disconnect only.
- Buttons keep `control-h` (`hit-min` below 1024px); Connect and Reconnect are `primary` fill, disabled is flat `paper-3` with `ink-4`. The usage switch is a `role="switch"` with a `line-2` track that fills `primary` when on and holds still while its request is in flight.
- Outcome line (Google result): a `role="status"` bar, `green` on `green-soft` for success, `red` on `red-soft` for a failure, `paper-2` for cancelled.
- Dialogs: native modal on `paper-3`, `line` edge, `md` radius, `shadow`, `min(34rem, 100vw − 2rem)` wide, title and Close in the head. Disconnect and replace ask inline in a `red`-edged `paper-2` panel naming the integration and account; secrets are `type="password"` fields that empty after every send.

### Entities

- Page: as wide as `--content-max` and centred. Kind filter tabs sit in a wrapping pill row over a `card-edge` rule (`primary` edge on `primary-soft` when pressed) with `tabular-nums` counts; below them a `paper-2` toolbar with a `card-edge` edge and `md` radius holds the search input, tag and category selects, and Clear filters action.
- Cards: `paper-2` fill, `card-edge` edge, `shadow-sm`, `lg` radius in a grid of `repeat(auto-fill, minmax(min(100%, 280px), 1fr))`. Titles clamp to two lines with safe wrapping (`overflow-wrap: anywhere`), kind badges pair `--tone-blue-*` (Brand), `--tone-cyan-*` (Product), `--tone-violet-*` (Character) and `--tone-amber-*` (Voice), tags cap at four chips with a `+n` chip, and Open, Edit and Trash actions sit at the foot.
- Detail and tabs: Overview, Versions and Runs sit in a `role="tablist"` with roving focus (Left/Right/Home/End) and a 2px `primary` underline on the active tab. Overview uses a 2:1 grid (stacking below 1024px) for details and signed-URL part previews beside metadata and tags; failed or expired previews retry once, then show a dashed `line-2` fallback on `paper-3` with Retry and no broken media element.
- Forms and dialogs: grouped `paper-2` sections with `card-edge` edges, `input-bg` fields on `input-border` (`red-strong` when invalid), and kind-locked editing after creation. Native modal `<dialog>` (`paper-3`, `line` edge, `md` radius, `shadow`) handles Asset Picker, Trash (showing linked run counts on `warning-soft`), Restore, Kind Switch and Unsaved Changes; focus starts on the safe action, Escape cancels unless busy, and controls hold `control-h` (`hit-min` below 1024px or on coarse pointers).
- States: loading uses `BusyRegion` and `Skeleton`; failures use `StatusBlock` with Retry; first-visit empty leads to `/entities/new` with no placeholder cards, and filtered empty announces via `aria-live="polite"` with one-click Clear filters.

## Do's and Don'ts

- Do take every colour from a token; no literal colour outside `packages/ui-kit/src/styles/tokens.css` (and `src/styles/tokens.css` for auth-only tokens).
- Do edit `packages/ui-kit/src/styles/tokens.css` first; it wins over this file on any conflict.
- Do give every new colour token a value in both the light and the dark block.
- Do add a row to `packages/ui-kit/src/styles/contrast.test.ts` or `src/styles/contrast.test.ts` for every new text or border pair.
- Do use `--z-*` tokens for shell and overlay stacking; never introduce raw numeric `z-index` values on overlays.
- Don't use opacity to dim text; disabled controls are the only exception.
- Don't write `gradient(`, `backdrop-filter`, a blur or a glow shadow outside the auth shell; there is one accent, `primary`.
