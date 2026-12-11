# ELEVENGUARD

ELEVENGUARD is an Android multi-protocol VPN client project.

## Current base

The initial source base is the official [WireGuard Android](https://github.com/WireGuard/wireguard-android) project.
Its original source files, license notices, and attribution are retained. The upstream README is preserved as
[WIREGUARD_UPSTREAM_README.md](WIREGUARD_UPSTREAM_README.md).

## Planned architecture

- A redesigned ELEVENGUARD Android interface
- WireGuard backend based on the upstream Android implementation
- A separate Xray-core backend for supported proxy protocols
- A unified Android VPN service and connection manager
- Import support for configuration links, files, clipboard, and subscriptions

No protocol implementation is considered complete until it is integrated and tested.
