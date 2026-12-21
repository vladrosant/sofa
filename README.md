# Sofa 1.3

## Connect from Android

1. Install Sofa-Android.apk over the previous app. Start Sofa from Desktop > Sofa if the green couch is missing from the tray near the clock.
2. Right-click the couch. Windows Private networks are eligible automatically. For a trusted home network marked Public, choose **Allow this network** and wait a few seconds. This saves the Windows network ID in Sofa. **Forget network** removes that choice.
3. Select **Pair new device**. Grant local network access on Android if prompted. Tap the matching Sofa name, enter the six-digit PIN and tap **Pair and remember this phone**. The PIN works once for five minutes.
4. Compare the 16-character code on both screens before tapping **Codes match**. Pair once after upgrading from 1.2. Future launches reconnect automatically, including after the PC restarts or changes IP address.
5. Drag to move, tap to click, or scroll with two fingers. Focus the destination on Windows, type on Android, then tap **Send to computer**. The field holds 350 UTF-16 units. Esc, Tab, Backspace and Enter have separate buttons.

## Reconnect or forget

Sofa tries the last address first, then searches for the same PC by its public key identifier. Allow a few seconds. If the router blocks multicast discovery, choose **Find nearby PCs** or enter the address shown by Windows. On an already paired phone use **Manage PC** and **Reconnect** to update the address without a new PIN.

To remove access, select **Forget** next to the phone model in the Windows tray, even if the phone is offline. On Android, **Manage PC** > **Forget PC** removes the local pairing and requests revocation. If disconnected, revoke on Windows too. The Android app remembers one PC at a time. Browser sessions still expire after 12 hours or a host restart.

## Manage the PC

The tray menu lets you pause, resume, revoke everyone, toggle startup, restart or exit. Exit stops the host until you launch it or sign in again with startup enabled. The desktop launcher retries unexpected exits up to twice after a rapid failure. The tray runs in the signed-in desktop.

The PC accepts encrypted phone traffic on one local IPv4 interface, port 8765, from its own subnet. Windows Firewall still applies. If pairing fails, check the network selected in Sofa and whether Windows permits inbound connections on that network. No Windows firewall rule is installed by Sofa. A change of network can take several seconds to register.

Use the native Android app for certificate verification. The optional web page uses the same HTTPS address with a locally generated certificate. Browsers may reject it. The loopback HTTP endpoint is for desktop management only.

Keep the project directory in place, including work/host-libs, work/discovery-libs and work/identity. Windows protects the PC identity and trusted phone records under the signed-in account. The desktop shortcuts reference the project. Runtime records and logs are in Desktop/Sofa/Runtime. For a fresh Windows setup install Python 3.13, run python -m pip install --target work/host-libs -r requirements.txt and run install-sofa.ps1 with -InstallStartup.
