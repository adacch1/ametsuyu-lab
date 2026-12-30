# Changelog

## 1.1.0

- The app updates itself. It asks GitHub once a day for a new version, and installs it after you tap **Update**.
- **Settings** starts with the version of the app. At the end, you see which devices the app met for real, and you find the source code and the privacy policy.
- If Android closes the app, the **Devices** tab shows how long your automation and your alerts paused. In the settings, **Battery use** helps you to prevent it.
- A CUKTECH device connects right after you sign in to Xiaomi. Your other supported devices then need no sign-in.
- After you pair a CUKTECH device again, the app asks for its token. Before, it tried the old one forever.
- An Anker device connects sooner after an update, and after you tap **Reconnect**.
- A power bank without a load shows no remaining time. On **Automation**, the times stay readable after you turn the phone. A double tap on the back arrow closes only one page.

Many functions ran only against simulated devices. Before you use the app, read [Supported devices](https://github.com/adacch1/ametsuyu-lab/blob/v1.1.0/README.md#supported-devices) and [Before you change a device](https://github.com/adacch1/ametsuyu-lab/blob/v1.1.0/README.md#before-you-change-a-device).

## 1.0.0

The first public version of Ametsuyu Lab.

- See the power, the voltage, and the current of every port live. The app supports the Anker models A2687 and A110A, and the CUKTECH models AD1204U and C2C615U.
- Switch ports, set timers, choose how the ports share the power, and change the display of a device.
- Open **History** to see the energy and its cost for each day, week, and month. Export the numbers as CSV.
- Open **Automation** to turn a port off when its device is full, or to stop a charge at a battery level. You can also switch ports on a schedule, and dim the screens at night.
- Open **Lab** to benchmark a port, check a cable, or find out why a charge is slow. You can also estimate the capacity of a power bank, and compare two ports.
- Put the widgets **All devices** and **One device** on your home screen.
- Sign in to Xiaomi once to get the token of a CUKTECH device. The app doesn't store your password.

Many functions ran only against simulated devices. Before you use the app, read [Supported devices](https://github.com/adacch1/ametsuyu-lab/blob/v1.0.0/README.md#supported-devices) and [Before you change a device](https://github.com/adacch1/ametsuyu-lab/blob/v1.0.0/README.md#before-you-change-a-device).
