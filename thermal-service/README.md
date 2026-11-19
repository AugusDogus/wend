# Thermal service

An LSPosed module for the PX6 head unit, scoped to the system framework (`android`). Hal9k's
system server keeps Android's `ThermalManagerService` but never starts it, so there is no
`thermalservice` binder, and newer WebView (in Spotify, Qute, Gmail) crashes with a
NullPointerException on `IThermalService` as it starts. This module starts the service at the
beginning of `startOtherServices`, as stock Android 10 does at boot (LSPosed loads modules from
inside `startBootstrapServices`, so that step cannot be hooked). With no thermal HAL the service
reports status none and accepts listeners, as on any such device. Where the system already
starts it, the module does nothing. It works with any WebView version, unlike the per-version
patched WebView in `thermal-webview-patch`, which it replaces.

Build with `./gradlew :thermal-service:assembleDebug`, install the APK, enable it in LSPosed with
scope `android` (and `system` for older LSPosed), and reboot. `adb shell service check
thermalservice` then says `found`, and LSPosed's module log has a `wend-thermal:` line.
Failures are logged and never stop the system from booting.
