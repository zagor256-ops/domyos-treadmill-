# Trakorama

**Run real routes on your treadmill.** Trakorama plays a video of a route at the speed you are running and sets the treadmill incline to match the terrain from a GPX file.

![Trakorama during a run: route video with virtual opponents, live data, leaderboard, map and gradient profile](docs/screenshot.jpg)

It runs on Android TV with a remote control, and in Chrome or Edge on a computer. The interface is available in English and Slovenian. There is no account and no subscription.

Author: Primož Škarget

## Features

- **Video that follows your speed.** Run faster and the video plays faster; stop and it pauses.
- **Automatic incline** from the GPX elevation, smoothed to protect the incline motor.
- **On-screen data:** speed, pace, distance, time to go, incline, heart rate zones, power, calories, map and a route profile coloured by gradient.
- **Virtual opponents:** runners at a steady pace, random runners, runners matched to your own speed, or the ghost of a previous workout. They appear on the video and on a live leaderboard.
- **Laps:** repeat a short route up to 20 times.
- **Programs and goals:** intervals, custom programs, distance or time goals with voice guidance.
- **Cool-down** after the finish, which you can interrupt at any time.
- **Profiles:** each runner has separate settings, opponents, records and history.
- **History and records,** with TCX export for services such as Strava and Garmin Connect.
- **Bike mode** for FTMS smart trainers (experimental, not yet tested on a real trainer).
- **Drawn scenery:** no video? The app draws a 3D road from the GPX, with the real bends and climbs. The surroundings are made up, or real if you download them: forest, water, fields, buildings and road surface from OpenStreetMap, and hills from public elevation data. Tested on Nvidia Shield.
- Metric or imperial units, dark or light theme.

### Bike mode

![Trakorama in bike mode: route video with virtual riders, cadence, power, leaderboard, map and gradient profile](docs/screenshot-bike.jpg)

Switch the sport to cycling in the settings and the app shows speed, cadence and power, and your opponents ride bikes. On an FTMS smart trainer the resistance follows the gradient of the route.

## What you need

| | |
|---|---|
| **Treadmill** | A Domyos treadmill with the older Bluetooth protocol, or any treadmill that supports the Bluetooth FTMS standard. Developed and used with the Domyos T540C; other models are untested. |
| **Device** | Android TV or another Android device with Android 6.0 or newer, or a computer with Chrome or Edge and Bluetooth |
| **Route** | A GPX, TCX or KML track, with a matching video file (MP4) or without one. No videos are included. |
| **Optional** | A Bluetooth heart rate monitor |

To run a track without a video, choose **No video: drawn scenery**. With **Download real surroundings**, the scenery follows OpenStreetMap and the real terrain. This needs internet once; the result is saved with the route. The area of the route is sent to two public servers (Overpass and AWS Terrain Tiles).

A video without a track also works: enter the route length under **Video only**. There is then no incline or map.

## Installation

### Android TV

1. Install the **Downloader** app from Google Play on the TV and allow it to install unknown apps.
2. In Downloader, enter the address of the APK from this repository:
   `https://github.com/zagor256-ops/Trakorama/releases/latest/download/trakorama.apk`
3. Confirm the installation. The app appears on the TV as **Trakorama**.

You can also download `trakorama.apk` from [the latest release](../../releases/latest), copy it to a USB drive and install it with a file manager.

To update, install the new APK over the old one. Your routes and history are kept.

### Android tablet or phone

The same APK runs on tablets and phones with Android 6.0 or newer (not yet tested on a real tablet).

1. On the device, download `trakorama.apk` from [the latest release](../../releases/latest).
2. Open the file and allow installation from unknown sources.
3. When you first connect, allow Bluetooth. On Android 11 or older, also allow location access and turn location on, because Android needs it to find Bluetooth devices.

Use the device in landscape. Close Trakorama on any other device first, because the treadmill usually accepts only one connection. On older devices, update **Android System WebView** in Google Play.

Routes and history are not synced between devices. Use the backup to move your history and settings, then load the video and track again.

### Computer

Download [`trakorama.html`](trakorama.html) and open it in Chrome or Edge. Nothing needs to be installed.

## Your first run

1. **Choose the language.** Open **Settings → Jezik / Language**.
2. **Fill in your profile.** Under **Settings → Profile**, enter your weight, height and maximum heart rate. They are used for the power estimate, step estimate and heart rate zones.
3. **Add the route.** On the home screen, choose the **Video** and the **GPX route**. The app remembers them for next time.
4. **Connect the treadmill.** Switch it on, close other apps that use it and select **Find and connect treadmill**. If it is not in the list, turn on **Show all Bluetooth devices** in the settings.
5. **Connect a heart rate monitor** if you have one.
6. **Add opponents** if you want company. **Opponents at my speed** is a good start.
7. Select **Start**, then press the **Start key on the treadmill console**. The belt never starts from the app.

To try the app without a treadmill, turn on **Simulated treadmill** and change the speed with the ↑ and ↓ keys.

### If the video and the route do not match

- If the video has an intro, enter its length in **More route options → Video start offset**.
- For a precise match, use **Sync video with GPS**. Find a recognisable place in the video, find the same place on the map and link them. A few points along the route are enough.

## Controls during a run

| Action | TV remote | Keyboard |
|---|---|---|
| Pause (slows down gradually) | OK | Enter |
| Speed −0.1 / +0.1 | ◀ / ▶ | `,` / `.` |
| Move to the on-screen buttons | ▲ | ↑ |
| Finish | Back twice | Esc |
| Shift the video by 1 second | – | `[` / `]` |
| Larger or smaller display | – | `+` / `-` |
| Fullscreen | – | `F` |

After a pause, continue with the Start key on the console.

After the finish, the incline goes to 0 % and the belt slows to walking speed for the cool-down (3 minutes at 3 km/h by default). Press OK to end it early. You can change or turn off the cool-down in **Settings → Treadmill**.

## Safety

- The app changes the speed and incline of a moving treadmill. **Always use the safety key** and stay within reach of the console.
- The **Stop key on the console** always works, whatever the app is doing.
- If the connection is lost, the app cannot stop the belt. Use the Stop key on the console.
- Set **Maximum treadmill incline** to what your treadmill supports.
- Try new features at a low speed first.

## Troubleshooting

| Problem | What to try |
|---|---|
| The treadmill is not found | Close other apps connected to it (E-Connected, Kinomap, QZ). On Android 11 or older, turn on location, which Android requires for Bluetooth scanning. |
| The console shows calories instead of kilometres | Change **Settings → Treadmill → Kilometres and calories on the treadmill console**. |
| The incline changes too often | Set **Incline responsiveness** to **calm**. |
| The video stutters | Set **Settings → Light display** to **Always on**. It turns itself on when the device cannot keep up. |
| The picture is black or green | Common with 4K, HEVC or 10-bit footage. In the Android app, set **Settings → Video player** to **Android** (plays without sound). If that does not help, the device cannot decode the video: convert it to MP4 (H.264, 1080p, 30 fps), use the camera's low-resolution `.lrf` file (DJI), or choose the drawn scenery. |
| The map shows only the route line | Map tiles need an internet connection. In a page opened as a local file, OpenStreetMap tiles are not available. |
| The saved route asks for the video again | The app remembers where the video is and does not copy it. Reconnect the USB drive or choose the file again. |
| There is no voice in your language | Voices come from the system. Install one in the text-to-speech settings of the device. |

## Your data

Workouts, routes and settings are stored on the device. Trakorama has no server of its own. Loading map tiles or downloading real surroundings contacts the map and elevation providers, which can see the area being shown.

Use **Save backup** and **Restore from backup** in the settings to move everything, including all profiles, to another device. On Android, backups and TCX files are saved in **Downloads/Trakorama**. Video files are not part of the backup.

## Building from source

The whole app is one file, `trakorama.html`. The Android project wraps it in a WebView and adds Bluetooth, speech and local video playback.

GitHub Actions builds the APK on every push to `main` or `master` and publishes it as the `latest` release. To build it locally, use JDK 17, Gradle 8.9 and the Android SDK:

```sh
mkdir -p app/src/main/assets/www
cp trakorama.html app/src/main/assets/www/index.html
gradle :app:assembleRelease
```

| Path | Purpose |
|---|---|
| `trakorama.html` | The app |
| `app/src/main/assets/www/android-bridge.js` | Connects the page to Android features |
| `app/src/main/java/si/domyostrail/app/` | Android code: main screen, Bluetooth, speech, video server |
| `.github/workflows/build-apk.yml` | Automatic build |

The project was previously called Domyos Trail, so the package name is still `si.domyostrail.app`.

## Credits and licence

The Domyos treadmill protocol is based on the work of the [qdomyos-zwift](https://github.com/cagnulein/qdomyos-zwift) project. Map data © OpenStreetMap contributors. Elevation data: [Terrain Tiles](https://registry.opendata.aws/terrain-tiles/) (Mapzen, with SRTM, EU-DEM and other sources).

Licensed under GPL-3.0.

Trakorama is an independent project. It is not affiliated with Decathlon, Domyos or any other company mentioned here.
