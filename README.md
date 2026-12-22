# sofa - a mouse and keyboard for your pc

use your android phone to control your windows or linux pc without getting up from the couch

[![android - download apk](https://img.shields.io/badge/android-download%20apk-27864B?logo=android&logoColor=white)](https://github.com/vladrosant/sofa/releases/latest/download/Sofa-Android.apk)
[![windows - setup](https://img.shields.io/badge/windows-setup-0078D4)](#windows)
[![linux - experimental](https://img.shields.io/badge/linux-experimental-E67424?logo=linux&logoColor=white)](#linux)

## requirements

- windows or linux with python 3.11 or newer
- android 8 or newer
- both devices on the same local network
- jdk 17 or newer and android sdk platform 37 to build the apk

## installation

### windows

clone the repo and run these from the project folder in powershell

```powershell
python -m pip install --target work/host-libs -r requirements.txt
powershell -ExecutionPolicy Bypass -File .\install-sofa.ps1 -InstallStartup
```

this starts sofa, adds a few shortcuts to your desktop and runs it when you sign in. leave out `-InstallStartup` if you'd rather start it yourself.

### linux

on ubuntu or debian, run these from the project folder

```bash
sudo apt install python3-venv python3-gi gir1.2-gtk-3.0 iproute2 xdotool
python3 -m venv --system-site-packages .venv
.venv/bin/python -m pip install -r requirements.txt
.venv/bin/python sofa.py
```

run sofa as your regular desktop user. choose your home network in the sofa window and leave it open. to start it again, run the last command.

sofa remembers connections managed by networkmanager. for other interfaces, **allow once** lasts until you exit sofa or the address disappears.

x11 uses xdotool. on wayland, your desktop needs a remote desktop portal that supports keyboard and pointer access. approve both when asked. linux support is experimental.

### phone

[download the latest apk](https://github.com/vladrosant/sofa/releases/latest/download/Sofa-Android.apk) and open it on your phone to install sofa.

<details>
<summary>build from source</summary>

open the `android` folder in android studio or build the apk from the project folder with the android sdk configured

```powershell
cd android
.\gradlew.bat assembleDebug
```

copy `app/build/outputs/apk/debug/app-debug.apk` to your phone and open it to install sofa.

</details>

## pairing

1. select **pair new device** from the couch icon in the windows tray or the sofa window on linux.
2. open sofa on your phone and allow local network access if asked.
3. select your pc, enter the pin and tap **pair and remember this phone**.
4. compare the codes on both screens. if they're the same, tap **codes match**.

sofa remembers one pc at a time, even if its ip changes. to switch computers, go to **manage pc** > **forget pc** and pair again.

if windows marks your home network as public, select **allow this network** in the tray first. if your pc still doesn't show up, enter the address from the pairing window.

## usage

- drag one finger to move the mouse
- tap to click or use the right click button
- scroll with two fingers
- click where you want to type. **live keys** sends each tap right away
- tap **shift** for one uppercase letter or **#+=** for symbols
- for accents, autocorrect or longer messages, use **compose** and tap **send to computer**

use the tray icon or linux window to pause sofa, forget a phone or exit.
