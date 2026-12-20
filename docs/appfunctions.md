# Galaxy Alarm AppFunctions (2.2.50)
 
This branch is an independent implementation, not an application of the unavailable Muse patch.

These are the only exported Android AppFunctions:
- **addAlarm**: hour 0–23, minute 0–59, label up to 80 characters. Creates a single alarm in the existing default group via the native schedule-and-persist path. Reports a successful schedule only after OS reservation. Duplicate requests return the existing alarm ID.
- **listAlarms**: up to 25 existing alarms sorted by ID, with strictly forward pagination. Returns only ID, time, label, enabled flag, and repeat days.
- **deleteAlarm**: accepts one positive ID and returns confirmation status plus a one-shot, immutable activity PendingIntent. This is not deletion success. The non-exported Galaxy Alarm confirmation screen must be launched and the user must choose Delete. Expired prompts, changed alarms, a locked device, cancellation, or an unknown ID leave the alarm intact.

This uses the Android system binding permission in the official AndroidX service. No custom caller permission, broadcast, network API, settings changes, or automatic backup upload is added for these calls. Existing alarm and feed UI is unchanged. Calls require an unlocked device and AppFunctions availability on the device. Use a supported Android testing caller and check the generated AppFunctions inventory in an APK; an installed third-party assistant's ability to discover, invoke, and present the confirmation UI must be tested on a real eligible phone separately.

Uses Google's first-party AppFunctions 1.0.0-alpha08 API because that version supports the existing compile SDK 36 / AGP 8.10 (the distributed 1.0.0 AAR requires SDK 37 and AGP 9.1). The minimum supported Android version for the rest of the app remains unchanged. See [AndroidX releases](https://developer.android.com/jetpack/androidx/releases/appfunctions#1.0.0-alpha08).
