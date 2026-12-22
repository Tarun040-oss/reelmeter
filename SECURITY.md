# Privacy & Security Audit — ReelMeter

This build was generated with strict zero-leakage defaults for personal use on your phone:

1. **Zero network permissions**: `AndroidManifest.xml` does not declare `INTERNET` or `ACCESS_NETWORK_STATE`. Android enforces this at the OS kernel level — the app physically cannot send data anywhere.
2. **Zero external SDKs**: Only official AndroidX and Material Components libraries are linked. No analytics, ads, crash reporters, or cloud SDKs.
3. **Zero cloud backups**: `android:allowBackup="false"`, `android:fullBackupContent="false"`, and `data_extraction_rules.xml` exclude all files and SharedPreferences from Google Drive backup and device transfer.
4. **Scoped AccessibilityService**: `reel_accessibility_config.xml` restricts events strictly to: com.instagram.android,com.google.android.youtube.
5. **No stored screen content**: Node labels are hashed with SHA-256 strictly in volatile RAM to detect when you scroll to a new video. Raw strings are never logged or written to disk.
6. **App-private storage**: Only daily integer counts and bubble X/Y coordinates are saved in `MODE_PRIVATE` SharedPreferences. Uninstalling removes everything.
