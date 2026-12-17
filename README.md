# WaveTap

Android-to-Windows audio relay prototype. Android captures eligible app playback and microphone input, sends two separately tagged PCM streams, and the Windows WPF receiver mixes them for playback.

## Status (do not overstate)

| Capability | Status |
|---|---|
| Android microphone capture | Source implemented; not device-tested |
| Android playback capture | Source implemented; subject to Android capture policy; not device-tested |
| Wi-Fi TCP transport | Source implemented; not end-to-end tested |
| USB via ADB reverse | Uses the same TCP transport; setup documented; not tested |
| Windows playback/mixing | Source implemented with NAudio; not compiled/tested |
| Bluetooth RFCOMM | Source implemented (RFCOMM, ADPCM); not compiled/tested |
| Signed release APK/EXE | Not available |

## Requirements

- Android 10+ (API 29+) phone. Android 13 is suitable.
- Windows 11 laptop.
- Android Studio/JDK 17/Android SDK 35 for APK builds.
- .NET 8 SDK for Windows builds.

## Quick start

See [BUILDING.md](BUILDING.md) for local builds and GitHub Actions builds.

For Wi-Fi, start the Windows receiver, allow TCP port 47831 through Windows Firewall on Private networks, then enter the laptop's LAN IPv4 address in the Android app. Both devices must be on the same local network.

For USB, enable USB debugging, connect the phone, run `adb reverse tcp:47831 tcp:47831`, then connect from Android to `127.0.0.1:47831`.

In Android, connect to start microphone capture. Then use the playback-capture button and approve Android's system consent dialog. Both streams are tagged separately and mixed on Windows.

For Bluetooth, pair the phone and laptop in system settings, start the Windows receiver, tick "Use Bluetooth" on the phone, pick the laptop, and connect.

## Protocol

PCM signed 16-bit little-endian, 48 kHz, stereo. Each frame contains a 10-byte header (`WVTP`, version, stream kind, payload length) followed by PCM payload. Stream kind 1 is playback; kind 2 is microphone. Bit 0x80 marks IMA ADPCM (used over Bluetooth): an 8-byte state header, then one byte per stereo sample pair.

## Limitations

Android playback capture only works for apps that permit capture. DRM/protected audio and some system/call audio are unavailable. Android may also restrict simultaneous microphone capture.
