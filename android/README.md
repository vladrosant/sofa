# Sofa for Android

This is Sofa's native Android client. It connects directly to the Sofa host on Windows or Linux, provides touchpad controls, and sends each **Live keys** tap immediately. **Compose** uses the Android keyboard and sends your draft when you tap **Send to computer**.

## Build and install

1. Install Android Studio with Android SDK Platform 37 and JDK 17 or newer. Review and accept the [Android SDK license](https://developer.android.com/studio/terms) if you agree to it.
2. Open this `android` folder in Android Studio and let Gradle sync. The included Gradle wrapper can also build from the command line with `.\gradlew.bat assembleDebug`.
3. Build the `app` debug APK, then install it on your phone from Android Studio or copy the APK to the phone and open it.
4. Start Sofa on Windows or Linux. Choose **Pair new device**, select the matching PC in Android and enter the six-digit PIN.
5. Approve Android's local network permission when asked. Keep both devices on the same private Wi-Fi network.

Sofa 1.4 discovers PCs via DNS-SD (_sofa-pc._tcp) and connects over HTTPS on port 8765. Compare the public key code with the computer pairing dialog before sending the single-use PIN. Android pins the PC public key and encrypts the pairing token using Android Keystore. See the project README for pairing and network settings.

The project targets Android API 37, so the operating system can ask for the local network permission required by current Android platform guidance.

The provided APK is signed with Sofa's personal release key. Keep `work/sofa-signing/sofa-release.p12` and `password.txt` backed up privately. Android requires the same key for future updates. The workspace can rebuild and sign with `android/sign-release.ps1` after the SDK is installed.
