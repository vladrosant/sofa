# sofa - a mouse and keyboard for your pc

use your android phone to control your windows pc without getting up from the couch

## requirements

- windows with python 3.13
- android 8 or newer
- both devices on the same local network
- jdk 17 or newer and android sdk platform 37 to build the apk

## installation

### pc

clone the repo and run these from the project folder in powershell

```powershell
python -m pip install --target work/host-libs -r requirements.txt
powershell -ExecutionPolicy Bypass -File .\install-sofa.ps1 -InstallStartup
```

this starts sofa, adds a few shortcuts to your desktop and runs it when you sign in. leave out `-InstallStartup` if you'd rather start it yourself.

### phone

open the `android` folder in android studio or build the apk from the project folder with the android sdk configured

```powershell
cd android
.\gradlew.bat assembleDebug
```

copy `app/build/outputs/apk/debug/app-debug.apk` to your phone and open it to install sofa.

## pairing

1. right-click the couch icon in the windows tray and select **pair new device**.
2. open sofa on your phone and allow local network access if asked.
3. select your pc, enter the pin and tap **pair and remember this phone**.
4. compare the codes on both screens. if they're the same, tap **codes match**.

you only need to pair once. sofa remembers your pc even if its ip changes.

if windows marks your home network as public, select **allow this network** in the tray first. if your pc still doesn't show up, enter the address from the pairing window.

## usage

- drag one finger to move the mouse
- tap to click or use the right click button
- scroll with two fingers
- click where you want to type on your pc, type on your phone and tap **send to computer**

right-click the tray icon to pause sofa, forget a phone or exit.
