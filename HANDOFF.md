# ELEVENGUARD handoff

## Working branch
- `feat/v2box-home-recreation`
- PR #5 remains open. Do not merge or push to `main`.
- Latest technical review work is being committed only to this feature branch.

## Xray/VLESS implementation status
- VLESS share-link parsing and profile persistence exist, including TLS ALPN and allow-insecure fields.
- The initial VLESS JSON builder supports TCP, WebSocket and gRPC with none/TLS/REALITY validation.
- WebSocket + REALITY is rejected. Vision is limited to TCP + TLS/REALITY. Unsupported flow values are rejected.
- VLESS parsing/persistence now also retain gRPC mode and authority; TLS/REALITY SNI falls back to transport host/authority/server as in v2rayNG. TLS fingerprint is omitted when the share link does not supply one.
- The first builder version did not match the pinned AndroidLibXrayLite TUN template: it used a generic `mtu` key and omitted the TUN name, user level, sniffing, and outbound stats policy.
- Corrected the TUN inbound to the pinned v2rayNG template shape: `name=xray0`, `MTU=1500`, `userLevel=8`, and HTTP/TLS/QUIC sniffing.
- Enabled Xray outbound traffic counters with `stats` and `policy.system.statsOutboundUplink/Downlink`.
- The AndroidLibXrayLite API at pinned commit `2588aa7d8eb8879a05ba98f263d13faf4facdaf1` confirms `CoreController.startLoop(config, tunFd)` writes the descriptor into the Xray TUN environment before starting the core.
- The TUN file descriptor must belong to the active Android `VpnService`; it is not created by the Xray JSON itself.

## Architecture review findings
- `XrayCoreBridge` currently initializes and controls Xray, but no app runtime path calls it.
- The current `GoBackend.VpnService` owns WireGuard's VPN interface and `GoBackend.setStateInternal` creates/establishes that interface internally before passing its detached fd to wireguard-go.
- The current app selects one `Backend` at startup (WireGuard Go or kernel backend); there is no Xray-aware backend or shared tunnel ownership coordinator yet.
- Therefore, adding a second independent VPN service without coordination would risk competing VPN ownership. Xray needs a deliberate mutually-exclusive lifecycle integrated with the app's existing backend/tunnel state.
- The pinned AndroidLibXrayLite callback interface does not expose a VpnService socket-protect callback. v2rayNG instead excludes its own package from the VPN builder, so the Xray process's outbound sockets bypass its own TUN. This must be applied by the service that establishes the TUN.
- Xray traffic stats require the config policy added above. Delay can use the pinned core controller's `measureDelay(url)`; both calls must be guarded against concurrent stop/reload.
- v2rayNG is GPL-3.0. Its architecture and config templates were studied, but source code was not copied into ELEVENGUARD.

## Verification
- The Actions run for commit `e52f965a52472028fcc509d1b2ca796f38ccb7d8` was still in progress during review; do not treat it as a completed result.
- A new commit updates the builder to match the pinned TUN template and enables stats. Verify its own Actions run before claiming success.
- No live VLESS server/emulator integration test has passed yet.
- Do not describe VLESS as a working connection until the app's VPN service starts Xray with a real TUN fd and a runner-hosted VLESS endpoint test passes.

## Remaining work
1. Integrate Xray profile import/select/delete into the app without changing the visual design.
2. Implement a single, mutually-exclusive VPN lifecycle for WireGuard and Xray; stop the previous tunnel before establishing the next one.
3. Apply self-package exclusion on the actual VPN builder before `establish()`; handle permission denial, service revoke, startup failure, and cleanup without leaking the TUN fd.
4. Start Xray only after successful VPN establishment; if Xray startup fails, close the interface and return a failed tunnel state.
5. Add lifecycle-safe real stats, delay, duration, and connection state.
6. Add runner-local VLESS server coverage using emulator host gateway `10.0.2.2`, generating test credentials during CI.
7. Run unit tests, APK build, existing emulator smoke test, and the VLESS connection test; record the exact Actions URL and result.
