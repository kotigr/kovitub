# kovitub

Android VPN helper that applies ByeDPI processing to traffic from the official YouTube Android app.

## What it does

- Uses Android's local `VpnService`; no remote VPN server or PC is required after installation.
- Adds only the official YouTube package (`com.google.android.youtube`) to the VPN allowlist. Other apps are not routed through kovitub.
- Uses ByeDPI as the local TCP proxy and hev-socks5-tunnel to forward packets from the VPN interface.
- Includes a lightweight native Android interface with light and dark themes.
- GitHub Actions builds a debug APK for arm64, armeabi-v7a, x86 and x86_64.

## Important limitations

The current build is an initial integration and has not yet been validated on the user's device or network. A successful APK build confirms compilation and native library packaging, not that every ISP restriction will be bypassed. Results depend on the network and its filtering method. YouTube may use UDP/QUIC as well as TCP; compatibility and fallback behaviour need real-device testing.

The VPN allowlist is package-based, so only the official YouTube app is selected. YouTube in browsers is intentionally not included.

## Build

Push to `main` or run **Android APK** manually from the Actions tab. Download the `kovitub-debug-apk` artifact from the completed workflow run.

## Third-party components

- [ByeDPIAndroid](https://github.com/dovecoteescapee/ByeDPIAndroid), including the ByeDPI native engine, GPL-3.0.
- [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel), MIT License.

The ByeDPI license is included in `THIRD_PARTY_LICENSES/ByeDPI-LICENSE`; the hev-socks5-tunnel license is included in `THIRD_PARTY_LICENSES/hev-socks5-tunnel-LICENSE`.
