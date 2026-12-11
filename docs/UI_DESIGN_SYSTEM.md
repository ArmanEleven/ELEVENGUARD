# ELEVENGUARD UI Design System

Status: design specification for the Android UI refresh  
Target branch: feat/elevenguard-v2box-inspired-ui  
Platform: Android (Kotlin + XML Views, existing WireGuard Android codebase)

## Product direction

Create a polished multi-protocol VPN client that takes interaction cues from V2Box without copying its visual identity. The product should feel native to Android while borrowing the restraint, hierarchy, and material clarity associated with premium iOS utilities.

Brand direction:
- Name: ELEVENGUARD
- Core palette: near-black, warm white, restrained signal red.
- Avoid: generic purple/blue gradients, excessive neon, overused dashboard cards, decorative charts without real data, fake glass blur that harms readability.
- Glass is an accent material, not the entire UI. Use translucent surfaces only where the platform can render them reliably; provide opaque fallbacks.

## Design principles

1. Task-first home: connection state and the primary connect/disconnect action must be understood immediately.
2. Clear information hierarchy: one primary action, one selected server, then supporting telemetry.
3. Real states only: never display invented ping, traffic, uptime, subscription quota, or connection state. If unavailable, show a clear unavailable/idle state.
4. Native behavior: preserve Android back navigation, touch targets, system bars, accessibility labels, dynamic font scaling, and reduced-motion expectations.
5. Progressive disclosure: advanced routing, DNS, and per-app controls belong in focused settings screens, not the home screen.
6. Distinct visual identity: each screen should have a clear purpose; do not reuse the same card grid everywhere.
7. Functional fidelity: every visible control must map to a real action or be explicitly presented as unavailable/coming later.

## Navigation model

Use a compact bottom navigation with three top-level destinations:
- Home
- Configs
- Settings

If the current app architecture makes bottom navigation too invasive for the first implementation, retain the existing activity/fragment navigation and introduce the same information architecture incrementally. Do not migrate to Compose solely for visual reasons.

## Home

Primary order:
1. Brand/header row with ELEVENGUARD wordmark and a small, truthful connection status.
2. Large connection surface with state-specific visual treatment:
   - Disconnected: neutral dark surface, red accent on the primary action.
   - Connecting: restrained progress animation and clear "Connecting…" label.
   - Connected: subtle active indicator; do not flood the screen with green.
   - Error: concise explanation and a retry or details action where supported.
3. Selected configuration row: name, protocol, and source (local or subscription).
4. Connect/disconnect action with a generous touch target.
5. Traffic information only when backed by actual backend counters. Show download/upload separately.
6. Secondary actions: choose configuration, test latency, open logs.

Avoid placing a fake map, decorative speed graph, or fabricated "security score" on the home screen.

## Configs

This is the main management surface and should be optimized for scanning:
- Group configurations by source: Local and each imported subscription.
- Add protocol filters (WireGuard, VLESS, VMess, Trojan, etc.) only for protocols actually supported by the importer/backend.
- Each row shows configuration name, protocol, source, and a real status/latency value when available.
- Clearly distinguish selected, active, and merely available configurations.
- Provide search and sort when the collection becomes large.
- Keep add/import actions easy to reach.

Import entry points:
- Subscription URL
- Configuration file
- QR code
- Clipboard
- Manual configuration (only for implemented formats)

The import sheet should explain accepted formats and show useful error messages. Never silently discard unsupported entries.

## Settings

Group settings by user intent:
- Connection: auto-connect, reconnect behavior, kill switch if implemented.
- DNS: DNS mode and resolver controls if implemented.
- Routing: per-app and route rules if implemented.
- Appearance: theme and motion preferences.
- Diagnostics: logs and troubleshooting.
- About: app version, licenses, and project information.

Do not expose settings that have no working implementation.

## Visual tokens

Suggested starting tokens (adjust after device screenshots):
- Background: #09090B
- Primary surface: #121216
- Raised surface: #1B1A20
- Primary text: #F4F1F2
- Secondary text: #A7A0A4
- Accent red: #E54855
- Subtle border: #302D33
- Success: muted, accessible green used only for confirmed connected state
- Error: accessible red/orange distinct from the brand accent

Spacing:
- 4dp base grid.
- Screen horizontal inset: 20–24dp.
- Main section spacing: 20–28dp.
- Compact row vertical padding: at least 12dp.
- Interactive touch targets: aim for 48dp minimum.

Shape:
- Cards/surfaces: 16–22dp radius.
- Small chips: fully rounded.
- Avoid nesting multiple rounded cards inside one another.

Typography:
- Use platform sans-serif with clear size/weight hierarchy.
- Screen title: 22–28sp.
- Section title: 13–15sp medium/bold.
- Main values: 24–32sp where appropriate.
- Supporting labels: 12–14sp; do not reduce below comfortable readability.

## Motion

- Short, purposeful transitions (roughly 160–240ms).
- Animate only meaningful state changes: connect, disconnect, selected server, sheet open/close.
- Respect system animator duration scale and avoid motion that blocks interaction.
- No perpetual pulsing or decorative motion.

## Accessibility and quality gate

Before merging:
- Verify contrast for text, icons, disabled controls, and status chips.
- Verify TalkBack labels and logical focus order.
- Verify 48dp touch targets.
- Verify large font/display size behavior.
- Verify portrait and landscape layouts and tablet two-pane behavior.
- Verify light/dark theme behavior if both are offered.
- Verify empty, loading, error, disconnected, connecting, and connected states.
- Confirm every displayed metric comes from a real source.
- Build and run on an emulator/device; XML compilation alone is not a visual QA pass.

## Existing codebase constraints

The current repository is based on the official WireGuard Android project and uses Kotlin with XML layouts and data binding. Preserve the existing implementation and licensing notices.

Important existing entry points observed on main:
- `ui/src/main/java/com/wireguard/android/activity/MainActivity.kt`
- `ui/src/main/java/com/wireguard/android/fragment/TunnelListFragment.kt`
- `ui/src/main/java/com/wireguard/android/fragment/AddTunnelsSheet.kt`
- `ui/src/main/res/layout/main_activity.xml`
- `ui/src/main/res/layout/tunnel_list_fragment.xml`
- `ui/src/main/res/layout/tunnel_list_item.xml`
- `ui/src/main/res/layout/add_tunnels_bottom_sheet.xml`
- `ui/src/main/res/values/colors.xml`
- `ui/src/main/res/values/themes.xml`

Preserve functional IDs and data-binding contracts unless their callers are updated in the same change. In particular, keep the current tunnel list adapter, selected tunnel behavior, add FAB, QR import, file import, and subscription import wired up.

The README explicitly states that the Xray controller bridge exists but the VPN service, profile conversion, and end-to-end Xray connection flow remain under development. The UI must not imply that Xray connectivity is complete until that backend is verified.

## Implementation sequence

1. Audit current layout, theme, drawables, and activity/fragment navigation.
2. Build the Home information hierarchy while preserving existing tunnel state and actions.
3. Refine Configs rows, empty state, selection, import sheet, and subscription grouping.
4. Organize Settings without exposing unfinished controls.
5. Add state-specific visuals and motion.
6. Run build, UI tests, accessibility checks, and device screenshots.
7. Review screenshots against the design goals and revise before merge.
