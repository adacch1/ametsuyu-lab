# Privacy policy

Ametsuyu Lab for Android (`app.chargehub`) · December 30, 2026

Ametsuyu Lab reads and controls chargers, power banks, and cables over Bluetooth. Your data stays on your phone, apart from what you send to Xiaomi or share yourself. To find updates, the app asks GitHub, and tells it nothing about you or your devices.

## Data we collect

None. The app has no analytics, no crash reporting, no advertising, and no tracking of any kind. The developer never receives any data from your device.

## Data stored on your device

- **Devices**. For each device, the app stores its Bluetooth address, its model, the name that it sends, and the name that you give it.
  An Anker device sends its serial number as its name.
- **Xiaomi tokens**. After you sign in to Xiaomi, the app stores the tokens of all supported CUKTECH devices in your account. The next device then needs no sign-in.
  It encrypts each token with a key in the Android Keystore, and stores the result.
- **ID for Anker devices**. The app creates one random ID, so an Anker device recognizes your phone.
- **Energy history**. The app stores the energy and the highest power of each port. It keeps each minute for five weeks, and each day without a limit.
  To delete the history, open **Settings**, and tap **Delete the energy history**.
- **Settings and rules**. The app stores your settings, the price of your energy, your schedules, limits, and timers, and the devices that your widgets show.
  It also stores the last settings that it sent to a power bank.
- **Updates and pauses**. The app stores the last answer from GitHub and its time. It also stores since when it runs in the background, and the last long pause after Android closed it.
- **Lab results**. The app stores the cable checks that you save, and the start of a capacity test.
- **Shared files**. When you share a CSV file or a report, the app keeps a copy in its cache until you share the next one.

The app keeps the live readings of up to 15 minutes and the last 500 lines of the connection log in memory only.
Android's system log receives the same lines and readings, so a bug report of your phone can contain them.

The connection log contains the serial numbers of your Anker devices, the names of your devices, and raw messages.
It never contains tokens or passwords. The log leaves your phone only if you copy and send it.

The app turns off Android backup. If you move to another phone, some phones can still copy the data of the app directly.
A copied token doesn't work on the other phone, because its key stays in the Keystore of the first one.

If you remove a device, the app deletes its token and its rules, and keeps its energy history. The tokens of devices that you never added stay until you clear app data.
When you clear app data or uninstall the app, Android deletes all data of the app.

## Network traffic

You can use the app without an internet connection. It uses the network only for these functions:

- **Updates of the app**. While the app is open, it asks `api.github.com` once a day which version is the newest. If GitHub doesn't answer, the app asks again the next time that you open it.
  After you tap **Update**, it asks once more, and then downloads the file from GitHub.
  These requests contain the name of the app. GitHub also sees the IP address of your connection.
  To turn the daily request off, open **Settings**, and turn off **Look for updates**.
  Android installs the file, and can check it with Google first.
- **Xiaomi sign-in**. A CUKTECH device needs a token from your Xiaomi account. When you sign in, the app connects to `account.xiaomi.com`, `sts.api.io.mi.com`, and `api.io.mi.com` with its regional servers over HTTPS.
  It sends your user name, an MD5 hash of your password, a random device ID, and the answer to a check, such as a code.
  The requests look like those of the app Xiaomi Home. The app then reads the list of your devices in each region, and takes the tokens of the supported devices from it.
  The password stays in memory until the sign-in ends, and the session stays in memory until the app closes. The app stores neither of them.
  If Xiaomi asks for a check in the browser, Android opens the page of Xiaomi in your browser.
- **Firmware of the CUKTECH charger**. After you tap **Check for updates**, the app asks Xiaomi for the firmware of your charger, and downloads the file from a server of Xiaomi.
  It deletes the file after it checks and loads it.
- **Network page**. If you turn on **Show the readings on your network**, the app serves a page in your local network. It shows the names, the readings, and the battery levels of your devices.
  Every browser in the same Wi-Fi or Ethernet network can read this page. It has no password and no encryption, and it can't change anything. The page is off by default.

The [privacy policy of Xiaomi](https://privacy.mi.com/all/en_US/) covers the data that you send to Xiaomi.
The [privacy statement of GitHub](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement) covers the requests to GitHub.

## Bluetooth traffic

The app sends your commands to your devices. For the connection, an Anker device also receives the random ID, the country in the settings of your phone, the time, and the time zone.
If you send a picture to the screen of an Anker device, the device stores it.

## Spoken alerts

If you turn on **Read alerts aloud**, the app passes the text of each alert to the text-to-speech service of your phone. The provider of that service controls how it handles the text.

## Permissions

- **Nearby devices**. The app finds your devices and connects to them. It doesn't derive your location from Bluetooth.
- **Notifications**. The app shows the live power and your alerts.
- **Internet and network state**. The app uses them for the functions under **Network traffic**.
- **Foreground service for connected devices**. The app keeps the connection to your devices after you leave it.
- **Device restart**. The app starts again after a restart of the phone. To turn this off, open **Settings**, and turn off **Stay connected in the background**.
- **Wake lock**. The app keeps the processor awake during a firmware update.
- **Installation of apps**. The app installs its own updates after you tap **Update**. It installs nothing else.
- **Battery use**. After you tap **Allow** or **Battery use**, the app asks Android to let it run without limits, so the automation goes on.

## Children

The app does not collect data from anyone, including children.

## Changes

We publish changes on this page and update the policy date.

## Contact

For questions about this app, [open an issue in the Ametsuyu Lab repository](https://github.com/adacch1/ametsuyu-lab/issues/new/choose). An issue is public, so leave out private data.
