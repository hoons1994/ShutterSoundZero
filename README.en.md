# ShutterSoundZero

[한국어](README.md) · [日本語](README.ja.md)

This guide covers **v1.6.14**. After pairing, the app searches for a connection up to five times. You can check the attempt number or cancel the search from the home screen or notification. [Release notes](https://github.com/hoons1994/ShutterSoundZero/releases/tag/v1.6.14)

ShutterSoundZero changes the Galaxy camera setting (CSC) that forces the shutter sound to play. On phones that honor this setting, the camera can follow the phone’s sound mode. Take a photo with the default camera to check the result. Camera apps, firmware, sound mode, and system volume can all affect what you hear.

## Requirements and installation

- A Galaxy device running Android 11 or later. Initial setup requires Wi-Fi, Developer options, and wireless debugging. You can do it on the phone without a PC, USB cable, or separate ADB app.
- Download the official APK from [GitHub Releases](https://github.com/hoons1994/ShutterSoundZero/releases/latest). Official versions from v1.5.4 onward use the same package ID and signing key and can be updated in place. Version v1.5.5 was withdrawn. If you are moving from v1.5.3 or earlier, uninstall the old app, install the current version, and complete initial setup again.
- The app follows your language settings. Korean is the default, with Japanese and English translations. Language support does not establish compatibility with a particular regional model, carrier, or One UI build.

Choose **Settings → Appearance → Language** to change the language for ShutterSoundZero. **Follow system settings** is selected by default. You can also choose **한국어**, **日本語**, or **English**.

### Setting up again after an update

Open the guide from the update notification, **Reapply camera mute** on the home screen, or **Settings → Camera settings → Reapply camera mute**. If the guide still shows the first step after you have enabled Developer options, tap **Developer options are already on**.

## Initial setup

Open the app. On Android 13 or later, allow notifications so you can enter the pairing code. On Android 17 or later, allow local network access when prompted.

1. Tap **Start setup** on first launch. If you chose **Later**, tap **Start setup** on the home screen. If Developer options are off, open About phone → Software information and tap Build number seven times. Complete the screen lock check if asked, then return to the app.
2. Connect to Wi-Fi if needed. Tap **Enable wireless debugging**, turn it on in device settings and allow the connection. If it is already on, tap **Start connection guide**. Reconnection skips completed steps.
3. Choose **Pair device with pairing code**. Keep the window open and expand the ShutterSoundZero notification. When the app finds the window, tap **Enter code** and enter the six-digit pairing code.
4. The app applies camera mute automatically after connecting. Check the result in the same notification, then take a photo to check the shutter sound.

If you paused setup, tap **Continue setup**. After connecting, the app obtains permission to change the setting, disables forced shutter sound, and tries to turn wireless debugging off. If debugging stays on, turn it off yourself.

## Reapply or restore the camera setting

If the home screen shows **Default setting restored**, you can leave it as it is. If an update resets the camera setting and you see **Mute setting is off**, tap **Reapply camera mute** and follow the guide. You can reuse a valid pairing without entering another code. The app checks the setting on your phone. Take a photo with the default camera to check the sound.

To restore the original behavior, choose **Settings → Camera settings → Restore default shutter sound**. If you grant local network access again during restoration, return to the app and tap **Restore default** to confirm. Revoking the permission link cancels any pending change.

**To change the phone’s sound mode only while the camera is open**, use **Camera sound mode routine** in Settings. Choose **Mute** or **Vibrate** and tap **Add routine**. In Modes and Routines, the preset opens as **Camera - Mute** or **Camera - Vibrate**. Check the Camera app condition, the sound mode action, and the option to return to the previous settings when the routine ends. Then save. Enable only one of the two routines. This changes how calls and notifications sound while using the camera. The CSC shutter sound setting is separate. System menu names may vary by device.

## Troubleshooting

- **No code entry notification** — Allow app notifications and check the **Device connection guide** channel. If the notification settings screen is unavailable, check notifications in the app’s info screen. While waiting for a code, tap **Show notification again** on the home screen.
- **Wireless debugging is blocked:** Check Wi-Fi and the security settings on your phone. If you temporarily disable Auto Blocker, turn wireless debugging off and re-enable Auto Blocker when finished.
- **Setup stopped after the code was accepted** — Keep Wi-Fi and wireless debugging on. Tap **Retry connection and setup** to continue without entering the code again.
- **Connection failed** — The app retries while the connection is starting. If authentication is rejected, automatic retries stop. If pairing has expired, choose **Pair again** in the connection error dialog. If you closed it, open Settings and select **Pair again**.
- **Credential errors keep returning:** Check your phone’s date and time first. If reconnecting does not help, **Settings → Advanced settings → Reset connection credentials** creates a new ADB key when you start pairing. You will need a new six-digit code.
- **The shutter still sounds:** Check the phone’s sound mode and system volume, then try the default camera. In Sound mode, zero system volume can also make the shutter inaudible.

## Report an issue

1. Go to **Settings → Contact and support → Report a problem**
2. Describe what you did just before the problem and review **Diagnostic report included in the email**. Leave out pairing codes and personal information.
3. Tap **Open email** to put your description and the report in the email body. No attachment is needed.
4. Check for **[Privacy]** at the end of the draft. If the text was cut short, copy the full report from the preview and replace the incomplete report in the draft. Review the draft and tap Send in your email app.

With the app in English or Japanese, you can switch the report and email labels to Korean in the preview. Your description and technical logs stay as written. You can save the diagnostics alone as a UTF-8 .txt file. Saving is optional.

The phone keeps up to 200 diagnostic events. The report summarizes up to five of the most recent failures and timeouts across that history, newest first. It also includes details for up to 50 recent events. You can add a description of up to 2,000 characters. To clear all stored events, tap **Delete diagnostic log**, then **Delete all**. Your description and app settings are kept.

## If you dismiss the pairing notification

While waiting for a code, dismissing the code entry notification while SSZ or a Settings screen opened from SSZ is visible shows a confirmation notification with actions to restore it or cancel setup. If you restore the code entry notification and dismiss it again, the app asks again. Dismissing the confirmation itself does not trigger another notification. No extra recovery prompt is posted while the app's task is minimized to the phone's home screen.

If the confirmation is gone or does not appear, open SSZ and tap **Show notification again**. This restores the notification and opens Developer options with wireless debugging highlighted. The highlight may vary by device. It preserves your saved connection credentials and whether you were applying or restoring the camera setting.

Leave the current pairing code window open. If you closed it, open a new code window in Wireless debugging and use the new code once the app finds the connection and offers **Enter code**. Dismissing a notification alone does not require reinstalling the app or resetting credentials. Allow notifications and the **Device connection guide** channel if they are blocked. The recovery button is hidden while a code is being submitted and after setup completes or is cancelled.

Android or One UI may suppress repeated heads-up pop-ups. Check the notification shade or use **Show notification again** if a pop-up does not appear.

## App updates

When the app opens, it checks GitHub for the latest stable release. If a newer version is available, a notice on the home screen links to that release. Navigating between screens in the same session does not repeat the automatic check.

**Settings → Notifications and status checks → App update notifications** is on by default. The app checks about every 24 hours when connected, even when closed. Power saving can delay checks. Each new stable version triggers one notification linking to its GitHub release. Blocking notifications or this channel skips background checks. Turning this switch off leaves the home notice and manual checks available.

Closing the card at the top of Home hides it for that version only. The blue dot stays on the Settings icon. Open **Settings → About → App updates** to see the installed version and update status. An automatic check failure does not show an error pop-up on the home screen; retry from Settings or open GitHub Releases directly. The app does not download or install APKs. You choose when to download and install an update.

## Testing alongside the release app

Run `./gradlew :app:assembleDebugSideBySide` (Windows: `.\gradlew.bat :app:assembleDebugSideBySide`). The APK in `app/build/outputs/apk/debugSideBySide/` uses the debug signing key and the package ID `io.github.hoons1994.shuttersoundzero.debug`. Look for **ShutterSoundZero Debug** and the **SSZ Debug** tile. The ordinary `debug` build shares the release package ID and cannot be installed alongside it.

The separate app has its own permissions, data and ADB keys. It uses `ShutterSoundZero-Debug` for new pairings. Both apps affect the same camera shutter and volume settings for the Android user. Developer options and wireless debugging are device-wide, so disabling wireless debugging in one app can interrupt the other.
