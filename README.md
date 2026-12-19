# Smart Mobile Network Monitoring System Using Predictive QoS Analytics

Starter Android application built with **Java + XML**, intended for development in VS Code.

## Included in this starter
- Detects the active network type (Wi-Fi, mobile data, Ethernet, or offline).
- Shows the device's local IPv4 address when available.
- Samples device-wide received/transmitted byte counters using Android `TrafficStats`.
- Estimates download/upload throughput from byte-counter differences.
- Performs a basic reachability/latency probe to `1.1.1.1`.
- Displays a starter QoS category (Good / Fair / Poor) based on measured latency and throughput.

## Important limitations
- Android does not expose every app's packet contents or all source/destination IP flows to an ordinary app. This starter does not perform packet sniffing.
- `TrafficStats` device-wide counters may return `UNSUPPORTED` on some devices and are not guaranteed to represent only this app.
- The latency probe uses `InetAddress.isReachable`; Android/device/network behavior can affect results. It is a basic probe, not a guaranteed ICMP ping.
- The QoS label in this starter is a transparent rule-based baseline, **not yet a trained machine-learning prediction**. The next development phase can collect labeled measurements and integrate a Random Forest model.
- Run monitoring only on devices/networks you own or are authorized to test.

## Requirements
- Windows 10/11
- JDK 17
- Android SDK Platform 35 and Build Tools (35.0.0 or compatible)
- Gradle 8.9 or use a Gradle Wrapper generated locally
- VS Code (Java Extension Pack recommended)

## Open and build in VS Code
1. Extract this ZIP.
2. Open the `Smart_Mobile_Network_Monitoring` folder in VS Code.
3. Ensure JDK 17 and Android SDK are installed.
4. Set `ANDROID_HOME` to your Android SDK folder. Common Windows location:
   `C:\Users\<your-user>\AppData\Local\Android\Sdk`
5. In PowerShell, from the project root, run:
   ```powershell
   gradle assembleDebug
   ```
6. The APK will be created at:
   `app\build\outputs\apk\debug\app-debug.apk`

If you have no Gradle installation, install Gradle 8.9 or generate a wrapper once with:
```powershell
gradle wrapper --gradle-version 8.9
```
Then build using:
```powershell
.\gradlew.bat assembleDebug
```

## Install on an Android phone
Enable Developer options and USB debugging, connect the phone, then run:
```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```
Alternatively, copy the APK to the phone and open it to install (you may need to allow installation from that source).

## Project structure
```text
Smart_Mobile_Network_Monitoring/
├── app/
│   ├── build.gradle
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/sravanthi/smartnetworkmonitor/MainActivity.java
│       └── res/
│           ├── layout/activity_main.xml
│           └── values/strings.xml
├── build.gradle
├── settings.gradle
├── gradle.properties
└── README.md
```
