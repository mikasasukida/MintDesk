# MintDesk

MintDesk is an experimental remote desktop/control project for personal campus-network use.

## Current Features

- Windows host captures desktop frames.
- GPU BGRA to NV12 conversion.
- NVIDIA NVENC H.264 stream.
- Android Kotlin client with MediaCodec decoding.
- TCP video stream on port `9000`.
- TCP input control on port `9001`.
- TCP clipboard/file sync on port `9002`.
- Mouse, keyboard, wheel, right click, function keys, and game-mode relative mouse.
- Local saved device card on Android.
- Host-side configurable stream resolution and FPS.
- Bidirectional clipboard text, screenshot, and file transfer.
- Android `F10` file panel for received files and sending files back to Windows.
- Android client can check GitHub for updates and install downloaded APKs through Android's system installer.
- Drag files onto the dedicated upload box in the Windows Host window to queue them for Android transfer.
- No application-level 100 MB file limit; practical limits still depend on available memory and storage.
- Windows clipboard files are offered to Android first; the user chooses when to download them.
- Minimizing or closing the Windows Host window keeps the Host running in the system tray. The tray menu can reopen the window or exit and stop the Host.

## Project Layout

```text
MintDeskHost/
  Windows C++ host and desktop launcher

MintDeskClient/
  Android Kotlin client

release/
  Development build package
```

## Windows Host

Build environment used during development:

- Windows
- MinGW from CLion
- CMake
- NVIDIA Video Codec SDK
- NVIDIA driver with NVENC support

Runtime package is included under `release/`.

The current Windows Host package is **0.3.2**. Its launcher stays in the system
tray when minimized or closed, so the tablet connection continues in the
background. Right-click the tray icon to reopen the launcher or exit the Host.

Start `MintDeskHostApp.exe` for the desktop interface. It shows the current
IPv4 address, the video/input/file ports, Host status, the received-file
folder, and the Host configuration file. The launcher starts the capture
engine in the background.

Host config file:

```ini
resolution=1920x1200
fps=60
```

Files sent from Android are saved on Windows under:

```text
D:\MintDesk\Received
```

To send a file from Windows to Android, drag it onto the upload box in
MintDeskHost, then open the Android `F10` file panel and refresh the list.
The upload box can be repositioned inside the Host window. Small files can
also continue to use the normal clipboard copy workflow.

Files copied on Windows appear in the Android file panel as pending downloads.
Tap `DOWNLOAD` to transfer and save a selected file.

Supported resolution presets:

- `native`
- `2560x1600`
- `1920x1200`
- `1680x1050`
- `1280x800`

## Android Client

Build environment used during development:

- Android Studio
- Kotlin
- Android SDK 37
- NDK side by side
- CMake

The current client targets `arm64-v8a`.

Android debug build version `0.1.8` is available from the
[latest GitHub Release](https://github.com/mikasasukida/MintDesk/releases/latest).
The app checks the release's `android-latest.json` asset when the user taps
**检查更新**.

## Status

This is a development build, not a polished production release.
