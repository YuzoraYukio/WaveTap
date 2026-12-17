# Building WaveTap

## Current scope

This source drop is an early prototype with Wi-Fi, USB and Bluetooth code. None has been tested on devices.

## Build locally

### Android APK

Requirements: Android Studio, JDK 17, Android SDK Platform 35, and Gradle 8.9.

```powershell
cd android
gradle assembleDebug
```

Output: `android/app/build/outputs/apk/debug/app-debug.apk`.

### Windows app

Requirements: Windows 11 and .NET 8 SDK.

```powershell
dotnet publish windows/WaveTap.Windows/WaveTap.Windows.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -o artifacts/windows
```

The main executable will be `artifacts/windows/WaveTap.Windows.exe`.

## Build both using GitHub Actions

1. Create a GitHub repository and upload this project.
2. Open **Actions** and select **Build WaveTap**.
3. Choose **Run workflow**.
4. Download the two artifacts from the completed workflow run.

The workflow builds a debug APK and a self-contained Windows x64 publish. These are build artifacts, not signed production releases.

## Testing checklist

- Verify the Windows firewall allows TCP 47831 on a Private network.
- Confirm both devices are on the same LAN for Wi-Fi.
- For USB, enable Android USB debugging and run `adb reverse tcp:47831 tcp:47831`.
- Connect from Android and grant microphone permission.
- Separately grant the Android system playback-capture consent.
- Test playback and microphone one at a time, then together.
- Check Android manufacturer battery/background restrictions if the service stops.

## Honest limitations

- Playback capture is subject to Android's app capture policy. Some apps, calls, DRM, and protected content cannot be captured.
- Microphone and playback are mixed at equal gain by the current Windows prototype; per-source gain controls are not in this build.
- Bluetooth sends compressed audio, so quality is a little lower than Wi-Fi/USB.
- The source has not been compiled or device-tested in the current environment. Use the build workflow to obtain binaries, then validate on the actual phone and laptop.
