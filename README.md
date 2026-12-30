# Hat Lights

Text, pixel art, animations, protogen faces and tiny games for Magic Display LED hats.

## Android app

1. On your phone, open the [latest release](../../releases/latest) and download `hat-lights.apk`.
2. Open the file. Android asks you to allow installs from your browser the first time.
3. Turn the hat on, close the Magic Display app, and press **Connect hat**.

The hat keeps playing while you use other apps or lock the screen. A notification stays up while the hat is connected, with buttons for **Next look** and **Disconnect**. If your phone stops it anyway, set the app's battery use to **Unrestricted** in Android's settings.

Needs Android 8 or newer.

### Faces and voice

The **Faces** tab has 60 protogen faces and a face maker. **Tune to my voice** learns your loudness, pitch and vowel sounds so the mouth moves like yours. **Voice commands** learns words you record and runs whatever you link to them. All of it runs on the device, and no sound is saved or sent.

### Wii Remotes

Open **Controller**, then **Connect a Wii Remote**, and follow the steps there.

- **Android:** the app answers the remote's odd PIN by itself. It's a Bluetooth address backwards: the remote's own with 1+2, or the phone's with SYNC. The buttons come through Linux's `hid-wiimote` driver, so the phone's maker has to have included it.
- **Motion on Android:** Android hides the remote's motion sensor from apps. With the free [Shizuku](https://shizuku.rikka.app/) app running, `WiiEyes` reads it as the shell user, without root. It only passes on Wii Remote input and looks up the phone's Bluetooth address.
- **Two remotes:** buttons on the second one do the same as the first until they get their own job. Paddle Versus, Tug Hat and Quick Draw give each player a remote.
- **Computer:** pair it in Windows with an empty PIN, then pick it in Chrome or Edge. This way also supports the Nunchuk, Classic Controller, tilt, shake, rumble and battery level.

### On the hat itself

Hold **Options** (or Start) on a controller to open a menu on the hat. Pick games, faces, shows and settings without touching the phone. Leave the phone unlocked with **Black out** on, because Android stops passing on buttons when the screen is really off.

### Games

Twenty-one games made for a 36×5 screen. Six are in 3D: a racer, a space flyer, a drone shooter, a maze, bowling and a slime dungeon. **Beat Hat** is a rhythm game with five built-in tunes, and it can turn your own audio files into levels.

### Controllers

Pair a controller in Android's Bluetooth settings, then open the **Controller** tab to choose what each button does. Switch on **Hat Lights controller** in Android's Accessibility settings to use it over other apps. The app can then swallow all controller input so other apps don't react, and **Black out** can cover the screen on top of any app while the controller keeps working. Android doesn't pass on controller buttons when the screen is really off. Android 13 and newer may block that setting for apps installed from a file: open the app's **App info** page, tap the three dots, and choose **Allow restricted settings**.

## Computer

Download `index.html` and open it in Chrome or Edge.

## How it's put together

- `index.html` is the whole app.
- `android/` wraps the same page in a small Android app that handles Bluetooth and background playing. `android/build.sh` builds it, and GitHub does that on every push.

The signing key is kept in the GitHub Actions cache. If GitHub clears it (after about a week without builds), the next version gets a new key, and you need to uninstall the old app before installing it. That erases saved drawings.

## Thanks

- Bluetooth protocol: [BryanGEP/casco-led](https://github.com/BryanGEP/casco-led) (MIT) and [Liberated Bread](https://github.com/liberatedbread/liberatedbread-protocol-specs) (Apache 2.0)
- 12-row font: [Spleen](https://github.com/fcambus/spleen) by Frederic Cambus (BSD 2-Clause)

Full notices are inside `index.html`. This is an independent project, not made by the Magic Display company.

The Android app includes the [Shizuku API](https://github.com/RikkaApps/Shizuku-API) (MIT License, Copyright (c) 2021 RikkaW).
