# Wi-Fi Clients Connected

An Android app that lists the devices connected to the same Wi-Fi network as your phone, and can notify you when a new device joins.

## Features

- **Network scan**: probes every address in the local /24 subnet (ICMP ping plus common TCP ports) and shows each device's IP address as results arrive.
- **Device names**: reverse DNS plus mDNS/Bonjour browsing (Chromecast, AirPlay, HomeKit, printers, SMB, SSH, and more) for friendlier names. Your own phone and the router are tagged.
- **MAC vendor lookup**: maps a MAC address to its manufacturer using the bundled IEEE OUI registry (`app/src/main/assets/oui.tsv`). Randomized/private MACs are labeled as such.
- **New-device notifications**: an optional switch runs a background scan every 15 minutes (WorkManager) and posts a notification for devices never seen before. The first scan only sets a baseline.

## Limitations

- **MAC addresses are usually unavailable on Android 10+**, because apps can no longer read the ARP table. Vendor lookup therefore only works where a MAC can be read (Android 9 or older, rooted devices).
- Devices that ignore pings, have none of the probed ports open and don't advertise mDNS services can be missed.
- Only a /24 subnet is scanned, and only over Wi-Fi.
- mDNS results depend on the router allowing multicast between clients.
- Background notifications can be delayed (15-minute minimum interval, plus battery optimizations). A device whose IP changes and has no MAC or hostname may trigger a false "new device" alert.

## Tech stack

- Kotlin, Jetpack Compose (Material 3)
- Coroutines and Flow
- `NsdManager` for mDNS
- WorkManager for background scans
- minSdk 24, targetSdk 36, compileSdk 37

## Project layout

| File | Purpose |
| --- | --- |
| `NetworkScanner.kt` | Subnet sweep, reverse DNS, ARP read, merging results |
| `MdnsDiscovery.kt` | mDNS service browsing and resolution |
| `MacVendor.kt` | OUI vendor lookup |
| `KnownDevices.kt` | Persists seen devices and the notification preference |
| `NewDeviceWorker.kt` | Periodic scan and notifications |
| `MainActivity.kt` | Compose UI |

## Build and run

1. Open the project in Android Studio.
2. Run it on a **physical device** connected to your Wi-Fi (emulators use their own virtual network).

From the terminal (if no system Java is installed, point `JAVA_HOME` at Android Studio's bundled JDK):

```sh
./gradlew :app:assembleDebug
```

## Permissions

`INTERNET`, `ACCESS_WIFI_STATE`, `ACCESS_NETWORK_STATE`, and `POST_NOTIFICATIONS` (requested at runtime on Android 13+ when you enable notifications).

## Privacy

All scanning happens locally on your device. The app does not send any data off the device.
