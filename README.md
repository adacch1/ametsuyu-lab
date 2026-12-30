<p align="center">
  <img src="app/src/main/res/drawable-nodpi/ametsuyu.webp" width="96" alt="Ametsuyu Lab mascot with a blue laboratory flask as a hair clip">
</p>

<h1 align="center">Ametsuyu Lab</h1>

<p align="center">
  See and control the power of your Anker Prime and CUKTECH chargers on Android.
</p>

<p align="center">
  <a href="https://github.com/adacch1/ametsuyu-lab/releases/latest/download/Ametsuyu-Lab.apk"><strong>Download the APK</strong></a>
  · <a href="https://github.com/adacch1/ametsuyu-lab/releases/latest">Release notes</a>
  · <a href="PRIVACY.md">Privacy policy</a>
</p>

<p align="center">
  <a href="https://github.com/adacch1/ametsuyu-lab/releases/download/v1.0.0/Ametsuyu-Lab-landscape.mp4">
    <picture>
      <source media="(prefers-reduced-motion: reduce)" srcset="media/poster.png">
      <img src="media/preview.webp" width="100%" alt="Silent video loop: Ametsuyu Lab shows the live power of two ports, and sets a timer for one of them">
    </picture>
  </a>
</p>

<p align="center">
  Watch the 30-second video with sound:
  <a href="https://github.com/adacch1/ametsuyu-lab/releases/download/v1.0.0/Ametsuyu-Lab-landscape.mp4">landscape video</a>
  or <a href="https://github.com/adacch1/ametsuyu-lab/releases/download/v1.0.0/Ametsuyu-Lab-portrait.mp4">portrait video</a>.
  <br>The devices in the videos and in the screenshots are simulated, and their readings and costs are examples.
</p>

Ametsuyu Lab is an Android app that shows the power, the voltage, and the current of every port on your charger, power bank, or cable.
It talks to each device directly over Bluetooth, and it keeps your energy history on your phone.
It has no account of its own, no analytics, and no ads.

Ametsuyu Lab is an independent project. Anker, CUKTECH, and Xiaomi have no part in it, and they don't support it.

<p align="center">
  <a href="media/screenshots/devices-light.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="media/screenshots/devices-dark.webp"><img src="media/screenshots/devices-light.webp" width="24%" alt="Devices tab: 226 W in total, and the ports of two chargers, a power bank, and a cable"></picture></a>
  <a href="media/screenshots/device-light.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="media/screenshots/device-dark.webp"><img src="media/screenshots/device-light.webp" width="24%" alt="Page of the Anker charger: a drawing of the charger with cables to three port tiles, each with watts, volts, and a switch"></picture></a>
  <a href="media/screenshots/history-light.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="media/screenshots/history-dark.webp"><img src="media/screenshots/history-light.webp" width="24%" alt="History tab: 3.50 kWh in one week, with its cost, a chart of seven days, and the share of each device"></picture></a>
  <a href="media/screenshots/automation-light.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="media/screenshots/automation-dark.webp"><img src="media/screenshots/automation-light.webp" width="24%" alt="Automation tab: dimmed screens at night, and two schedules that turn ports on and off"></picture></a>
</p>

<p align="center">
  <a href="media/screenshots/lab-light.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="media/screenshots/lab-dark.webp"><img src="media/screenshots/lab-light.webp" width="24%" alt="Lab tab: benchmark, cable check, slow-charge check, battery capacity, and comparison of two ports"></picture></a>
  <a href="media/screenshots/cable-light.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="media/screenshots/cable-dark.webp"><img src="media/screenshots/cable-light.webp" width="24%" alt="Cable check: the cable is good, because the voltage stays steady under a load of 66 W"></picture></a>
  <a href="media/screenshots/widgets-light.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="media/screenshots/widgets-dark.webp"><img src="media/screenshots/widgets-light.webp" width="24%" alt="Three widgets: all devices, the ports of the Anker charger, and the ports of the power bank"></picture></a>
  <a href="media/screenshots/notification-light.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="media/screenshots/notification-dark.webp"><img src="media/screenshots/notification-light.webp" width="24%" alt="Notification with one row for each device, and buttons to turn all ports off and to disconnect"></picture></a>
</p>

## Features

- **Devices.** See every port live, with a chart of up to 15 minutes. Switch ports, set timers, choose how the ports share the power, and change the display of the device.
- **History.** See the energy and its cost for each day, week, and month. Export the numbers as CSV.
- **Automation.** Turn a port off when its device is full, or stop a charge at a battery level. Switch ports on a schedule, and dim the screens at night.
- **Lab.** Benchmark a port, check a cable, or find out why a charge is slow. You can also estimate the capacity of a power bank, and compare two ports.
- **Widgets.** Put all devices on the home screen, or one device with its ports.
- **Other screens.** Use the full-screen view on your desk, the notification, or a read-only page for browsers in your local network. The page is off by default.
- **Material 3 Expressive design.** Use the light or the dark theme, with the colors of the app or of your wallpaper.

## Supported devices

| Device | What the app can do | What ran on a real device |
|---|---|---|
| Anker Prime Charger 160W (A2687) | Readings, control, and screen picture | Readings |
| Anker Prime Power Bank 26K 300W (A110A) | Readings, control, charge limit, and screen picture | Connection and battery level |
| CUKTECH 10 GaN Charger Ultra (AD1204U) | Readings, control, and firmware update | Nothing |
| CUKTECH 10 Ultra 2-in-1 cable (C2C615U) | Readings and cable check | Xiaomi sign-in and readings |

Everything else in this table ran only against simulated devices, so be ready for surprises.
If you own one of these devices, [report what works and what doesn't](https://github.com/adacch1/ametsuyu-lab/issues/new/choose).
The app doesn't support other models.

## Requirements

- A phone with Android 13 or later.
- A supported device within Bluetooth range.
- For a CUKTECH device, the Xiaomi account that the device is paired with, or the token of the device.

## Install

1. On your phone, download [`Ametsuyu-Lab.apk`](https://github.com/adacch1/ametsuyu-lab/releases/latest/download/Ametsuyu-Lab.apk).
2. Open the file. If Android prompts you, allow your browser or file manager to install apps.

To verify the download on a computer, save the [SHA-256 checksum](https://github.com/adacch1/ametsuyu-lab/releases/latest/download/Ametsuyu-Lab.apk.sha256) to the same folder as the APK.
Then run the following command from that folder:

```sh
sha256sum -c Ametsuyu-Lab.apk.sha256
```

Every release has the same signing key. The certificate names `CN=Ametsuyu Lab`, and has this SHA-256 fingerprint:

```
1d355cc8c67108329bd8955952f8ac42569db3e99b7fc4a9e48efd16f0a555f3
```

To see the certificate of an APK, use `apksigner verify --print-certs Ametsuyu-Lab.apk` from the Android SDK.

## Update the app

While the app is open, it asks GitHub once a day for a new version. If there is one, the picture of Ametsuyu on the **Devices** tab wears an orange lantern.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="media/screenshots/update-dark.webp"><img src="media/screenshots/update-light.webp" width="30%" alt="Settings page: the version of the app on top, and a tile with the buttons What's new and Update"></picture>
</p>

1. Tap the picture of Ametsuyu to open **Settings**.
2. To see what changed, tap **What's new**.
3. Tap **Update**. On mobile data, the app asks you before the download.
4. The first time, Android asks you to allow installations from Ametsuyu Lab. Allow them, and then confirm the update.
   Android can't ask while you use another app. If you left Ametsuyu Lab during the download, open it again.

The app closes for a moment. Your devices, your settings, and your history stay.

Before the installation, the app checks the checksum, the package name, the version, and the signing key of the file.
The update waits while a firmware update, a recording, or the transfer of a picture runs.

To look for an update at any time, tap **Check for updates** in the settings.
To turn the daily check off, open **Settings**, and turn off **Look for updates**.

Version 1.0.0 doesn't look for updates. To update it, install the APK of a later version over the app.

### If Android blocks an update

Google wants to know the developer of every Android app, also of apps from outside Google Play.
From 2027 on, Android blocks the installation and the update of an app whose developer isn't registered with Google.
This app isn't registered. If your phone blocks an update for this reason, you have two options:

- On the phone, turn on what Google calls the *advanced flow*. The setup takes one day, and Google explains its steps in [How does the advanced flow work for users?](https://developer.android.com/developer-verification/guides/faq).
- On a computer with the Android SDK, install the APK over the app with `adb install -r Ametsuyu-Lab.apk`.

## Add a device

Each device accepts one Bluetooth connection at a time. Before you start, close the app of the vendor, such as Xiaomi Home.

On its first start, the app asks for access to nearby devices. It needs this access to find your chargers.

### Add an Anker device

1. Keep the phone near the device, and tap **Add device**.
2. When the device appears, tap **Connect**.
3. If the app asks you to, press the button on the device.

### Add a CUKTECH device

1. If you haven't paired the device in Xiaomi Home, pair it there first.
2. In Ametsuyu Lab, tap **Add device**.
3. When the device appears, tap **Get the token**.
4. Sign in with the Xiaomi account that the device is paired with. Xiaomi can ask for the text in a picture, for a code, or for a check in your browser.

The app then connects to your device. It also keeps the tokens of your other supported devices, so they need no sign-in.

### Why the app needs your Xiaomi account

A CUKTECH device answers only to a phone that knows its secret token.
Xiaomi Home creates the token when you pair the device, and Xiaomi stores it in your account.
To read the token, Ametsuyu Lab signs in to your account once:

- The app sends your sign-in only to the servers of Xiaomi, over HTTPS. It doesn't store your password or the session.
- The app encrypts the tokens of your supported devices, and stores them on your phone.
- Xiaomi doesn't document this kind of sign-in, so it can stop working.

If you already know the token, you don't need the sign-in. Tap **Enter the token by hand**, and enter its 24 characters.
A device gets another token each time you pair it in Xiaomi Home. If you did that, open the page of the device, and then tap **Get the token**.

### Go back to the app of the vendor

To free the connection for another app, open the page of the device, and then tap **More** > **Release for another app**.
To connect again, tap **Reconnect** in the same menu.

## Read the ports

Each port has its own color, and the app and the widgets use it everywhere.
C1 is blue, C2 is orange, C3 is green, and USB-A is violet.
The CUKTECH charger shows C1 in orange and C2 in blue on its own screen, so the app does the same.

On the **Devices** tab, a tube shows how the ports share the power.
A full tube means the rated power of the charger, or a full battery.

On the page of a device and in the widgets, a port that delivers power is a tile:

- **Watts.** The large number, and a line for the last 5 minutes. The strong end of the line is now.
- **Amps.** The liquid that fills the tile. The tile is full at 5 A.
- **Volts.** Six drops at the foot of the tile, for 5, 9, 12, 15, 20, and 28 V. The drop that the port reaches grows, and shows its value.

A cable runs from each socket in use to its tile. The drops in the cable move in the direction of the power.
To see the exact volts and amps, or to set a timer, tap the tile.

## Use the app every day

### Open the settings

To open **Settings**, tap the picture of Ametsuyu on the **Devices** tab.
There, you update the app, and choose the theme, the alerts, and the price of your energy.

### Rename a device

Open the page of the device, and tap the pencil. The app and the widgets show the name everywhere.
To go back to the original name, clear the field.

### Put a widget on the home screen

1. Touch and hold an empty part of the home screen, and then tap **Widgets**.
2. Find **Ametsuyu Lab**, and add **All devices** or **One device**.
3. If you add **One device**, tap the device that it shows.

A larger widget shows more. To choose another device, touch and hold the widget, and then tap **Settings** or **Reconfigure**.
If your launcher offers neither, remove the widget, and add it again.

### Keep the app running

The automation, the alerts, and the history need a running app, so Ametsuyu Lab starts again after a restart of the phone.
To turn this off, open **Settings**, and turn off **Stay connected in the background**.
The widgets then show **Not connected** while the app is closed.

Some phones close background apps to save power or memory. If that happens, the **Devices** tab shows how long the automation and the alerts paused.
To prevent it, do the following:

1. Open **Settings**, tap **Battery use**, and allow the app to run in the background.
2. If your phone has a switch for automatic start, turn it on for Ametsuyu Lab. To open the page of the app in the Android settings, tap **Battery use** again.

After the phone closes the app, a widget can keep its last numbers for about 11 minutes.

## Before you change a device

> [!WARNING]
> A failed firmware update can break the CUKTECH charger for good, and there is no known way to repair it.
> The authors of the installer never ran it on a real charger.
> Xiaomi Home offers the same updates without this risk.

> [!IMPORTANT]
> The charge limit of the power bank works only while Ametsuyu Lab is connected to it.
> Before you uninstall the app, turn the limit off.
> Otherwise, the power bank can stay blocked from charging.

- **Screen picture.** An Anker device stores the picture for good. You can replace the picture, but no known command deletes it.
- **Commands of the A110A.** They come from the analysis of another app, and not from documentation.
- **Modes of the A2687.** Two sources disagree about **C1 priority** and **Dual laptop**. If your charger does the opposite, [report it](https://github.com/adacch1/ametsuyu-lab/issues/new/choose).
- **Firmware installer.** It supports only the versions 2.1.2_0073 and 2.1.2_0079 of the model for China.

The app comes without a warranty, and you use it at your own risk.

## Permissions and privacy

Your devices, your history, and your settings stay on your phone. The developer never receives any data.

- **Nearby devices.** The app finds your chargers and talks to them. It doesn't use Bluetooth to find your location.
- **Notifications.** The app shows the live power, and warns you when a charge ends or a device gets hot. This permission is optional.
- **Internet.** The app asks GitHub once a day for a new version, unless you turn this off. It contacts Xiaomi only after you sign in or check for firmware. If you turn the network page on, the app serves it in your local network.
- **Work in the background.** The app keeps the connection to your devices, and starts again after a restart of the phone. It can ask you whether it can run without limits.
- **Install apps.** The app installs its own updates, and nothing else.

The [privacy policy](PRIVACY.md) lists everything that the app stores and sends.

## Report a problem

1. Repeat what fails, so the log contains it. The log holds the last 500 lines, until the app closes.
2. Open **Settings** > **Connection log**, and then tap **Copy**.
3. Paste the log into a text editor, and remove your private data.
4. [Open an issue](https://github.com/adacch1/ametsuyu-lab/issues/new/choose), and add the log.

> [!CAUTION]
> Everyone can read an issue on GitHub. The connection log contains the serial numbers of your Anker devices, the names that you gave to your devices, and raw messages.
> Before you post the log, replace the serial numbers and the names.
> Raw messages can hold a serial number as hexadecimal digits, so post only the lines that show the problem.

The log doesn't contain tokens or passwords.
To share the readings of a device as a picture, open its page, and then tap **More** > **Share a report**.
The picture leaves out the serial number and the Bluetooth address.

## Build the app

The build needs JDK 17 and an Android SDK with the packages `platforms;android-37.2` and `build-tools;36.0.0`.

1. Get the source:

   ```sh
   git clone https://github.com/adacch1/ametsuyu-lab.git
   cd ametsuyu-lab
   ```

2. Create the file `local.properties` with one line that names your SDK folder:

   ```
   sdk.dir=/path/to/Android/Sdk
   ```

3. Build the APK:

   ```sh
   ./gradlew :app:assembleRelease
   ```

Gradle writes the APK to `app/build/outputs/apk/release/app-release.apk`, and signs it with the debug key of your computer.
Android accepts an update only if it has the same key as the installed app.
Before you install your own build, uninstall the released version. This deletes its data.
For the same reason, your own build can find a release on GitHub, but it can't install it.

To debug the app, use `:app:assembleDebug`. A debug build is much slower, so don't judge the animations by it.

The photos of the products belong to their makers, so this repository has none, and the app draws the products.
If you have photos that you're allowed to use, `app/build.gradle.kts` explains how to add them to your own build.

## Run the tests

```sh
./gradlew :app:testDebugUnitTest
```

The tests check the frame formats and the ciphers against recorded frames and published test vectors.
They also check the automation, the energy math, the updates, the network page, and the layout of the widgets.

## Run the app without a device

The script [`tools/fake_devices.py`](tools/fake_devices.py) plays the device side of all four protocols on the virtual Bluetooth network of the Android emulator.
The notes at the start of the file list its requirements and its commands.

The simulated devices follow the same protocol notes as the app.
They prove that the app is consistent, and not that a real device behaves the same way.

## Find your way in the code

The package `app.chargehub` has the first name of the app, Charge Hub. The following paths are relative to `app/src/main/kotlin/app/chargehub`.

| Path | Content |
|---|---|
| `Hub.kt` | The devices, their connections, and the commands of the whole process |
| `Model.kt` | The device state that every screen shows |
| `anker/`, `miot/`, `ble/` | The protocols |
| `Automation.kt`, `Tools.kt`, `History.kt` | The rules, the measurements, and the energy history |
| `Saved.kt`, `Settings.kt` | The saved devices and their names, and the settings |
| `HubService.kt`, `LanView.kt` | The work outside the app window |
| `Release.kt`, `Updates.kt` | The updates from GitHub |
| `HubWidget.kt`, `WidgetSetup.kt` | The widgets: their updates, and the choice of a device |
| `WidgetViews.kt`, `WidgetPainter.kt` | The layout of each widget and of the notification, and the drawing of their parts |
| `ui/Theme.kt`, `ui/Tiles.kt`, `ui/Common.kt` | The look: the colors, the numbers, the tiles, and the parts that all screens share |
| `ui/Product.kt`, `ui/Cables.kt` | The pictures of the products with their live screens, and the cables |
| `ui/` | The screens |

To support another model, add it to `Model`, write a decoder and a command table, and add its advertising code to `Hub.kt`.
The page of a device builds itself from the list of controls that a session reports.

## Roadmap

These are ideas, and not promises.

- Test each function on real devices.
- Show the watts in the status bar on Android 16 and later.

## Credits

The protocol code follows the work of these projects:

- [ankered](https://github.com/djui/ankered), [SolixBLE](https://github.com/flip-dots/SolixBLE), [Charker](https://github.com/qzz0518/Charker), and [anker-solix-api](https://github.com/thomluther/anker-solix-api) for the Anker devices.
- [esphome-cuktech-ble](https://github.com/tsunglung/esphome-cuktech-ble) for the CUKTECH cable.
- [cuktech-app](https://github.com/akhilnarang/cuktech-app) for the CUKTECH charger, the Xiaomi sign-in, and the firmware installer. 


The icons are [Material Symbols](https://github.com/google/material-design-icons), and the font is a smaller version of [Google Sans Flex](https://fonts.google.com/specimen/Google+Sans+Flex).
The drawings of the products belong to this project.

Anker, CUKTECH, Xiaomi, and the names of their products are trademarks of their owners. This project uses the names only to say which devices it supports.

## License

Ametsuyu Lab is available under the [Apache License 2.0](LICENSE).
The work of other projects keeps its own licenses. You find their notices and their full texts in [`licenses.txt`](app/src/main/res/raw/licenses.txt), and in the app under **Settings** > **Licenses**.
