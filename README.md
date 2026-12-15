# kovitub

Android app prototype for a lightweight YouTube-focused network helper.

## Current status

- Initial Android project structure is in place.
- Lightweight native Android UI is included.
- Light and dark themes are available; the initial theme follows the device setting, and the sun/moon control switches manually.
- GitHub Actions builds a debug APK on every push to `main`.

## Important

The VPN/network engine is not integrated yet. The current app is an interface prototype and does not claim to bypass network restrictions. YouTube-only traffic selection and reliable packet forwarding require a separately implemented and tested VPN engine.

## Build

Push to `main` or run **Android APK** manually from the Actions tab. Download the `kovitub-debug-apk` artifact from the completed workflow run.
