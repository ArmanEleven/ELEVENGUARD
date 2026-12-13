# ELEVENGUARD handoff

## Working branch
- `feat/v2box-home-recreation`
- PR #5 remains open. Do not merge or push to `main`.

## VLESS step 1
- Reviewed and reused the share-link parser and profile store from `feat/v2box-configs-v2ray-subscriptions`.
- Extended parsed/stored TLS options with ALPN and allow-insecure fields.
- Added a first-pass Xray JSON builder for VLESS TCP, WebSocket and gRPC with none/TLS/REALITY validation.
- WebSocket + REALITY is rejected. Vision is limited to TCP + TLS/REALITY. Other flow values and gRPC flow are rejected.
- Added unit tests for the supported/unsupported validation matrix.
- This is an implementation slice only: UI import/select/delete, VPN service lifecycle, real counters/ping/duration, app exclusion, and emulator-to-runner VLESS integration remain unfinished.

## Verification
- No build or CI result has been confirmed for this commit yet.
- Do not describe the VLESS connection as working until the runner-hosted server test passes from the emulator and the existing smoke test passes.

## Next
1. Add VLESS profile import from clipboard and QR, display/select/delete with a VLESS badge.
2. Integrate Xray with the existing VPN service ownership so only one tunnel is active.
3. Exclude the app package from the VPN using Android's supported VPN builder API; verify actual Xray routing behaviour.
4. Wire real Xray stats, delay, connection duration and power/status UI.
5. Add runner-local VLESS server coverage through emulator host gateway 10.0.2.2, generating test keys during CI.
6. Run unit tests, APK build, existing smoke test and VLESS connection tests; record the actual Actions URL and results.
