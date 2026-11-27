# Files

A small, fast file manager for Android. It opens instantly, works on any phone
(no manufacturer-specific services), and needs only one permission: full access
to files and media.

## What it does

- **Home** — six quick buckets (Downloads, Documents, Images, Audio, Videos,
  Install files) with their total sizes, a strip of recently added photos and
  videos, storage usage for internal storage and any SD card, favorites and the
  trash.
- **Browse** — folder tree from internal storage or an SD card, list or grid
  view, breadcrumb you can tap to jump up, sort by name, date, size or type.
- **Selection** — long-press any item for a labelled action sheet. Tap more rows
  to add them to the selection, then share, copy, move, rename, delete,
  compress or extract several at once.
- **Search** — searches every file on the phone by name, using the media index,
  so results appear as you type.
- **Trash** — deleted files are moved to a recycle bin on the same volume
  (instant, no copying) and kept for 30 days. Restore or delete them from the
  Trash screen.
- **Zip** — compress files and folders to a `.zip`, extract archives in place.

## Build

Requirements: JDK 17+ and the Android SDK (platform 36, build-tools 36).

```bash
# point Gradle at your SDK
echo "sdk.dir=C:\\path\\to\\Android\\sdk" > local.properties

./gradlew assembleRelease
```

The APK lands in `app/build/outputs/apk/release/app-release.apk`.

### Signing

Release signing is read from a `signing.properties` file in the project root,
which is git-ignored:

```properties
storeFile=C:/path/to/release.jks
storePassword=…
keyAlias=files
keyPassword=…
```

Create the key once (PKCS12 needs the key password to match the store password):

```bash
keytool -genkeypair -v -keystore release.jks -alias files \
  -keyalg RSA -keysize 4096 -validity 10000 -storetype PKCS12
```

Without `signing.properties` the release build falls back to the debug key, so a
fresh clone still produces an installable APK — just not one you should ship.
Keep the keystore and its password backed up: losing it means the app can never
be updated in place on a device that already has it installed.

After cloning on a new machine, the steps are:

1. Restore `files-release.jks` from your vault to a path outside the repo.
2. `cp signing.properties.example signing.properties` and fill it in.
3. `echo "sdk.dir=..." > local.properties`
4. `./gradlew assembleRelease`
5. Confirm the key is the right one:
   `apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk`

## Install on a phone

1. Copy `app-release.apk` to the phone.
2. Allow "install unknown apps" for the app you open it with.
3. Open the app once and tap **Open settings** on the card at the top, then
   enable **Allow access to manage all files** for *Files*.

## Notes

- Minimum Android 11 (API 30), targets Android 16 (API 36).
- No internet permission, no analytics, no background services.
- File operations run off the main thread. Copies are written to a `.part` file
  and only renamed when complete, so an interrupted copy never leaves a
  corrupted file behind.

## Layout

```
app/src/main/java/com/aniruth/filemanager/
  MainActivity.kt     home screen
  BrowserActivity.kt  folder / category browser, search, and the folder picker
  TrashActivity.kt    recycle bin
  EntryAdapter.kt     list, grid and tile adapters
  Source.kt           directory, MediaStore and search data sources
  Fs.kt               copy, move, rename, delete, zip, unzip
  Trash.kt            recycle bin storage
  Thumbs.kt           thumbnail cache and decoding
  Storage.kt          volume list and free space
  Format.kt           human-readable sizes, dates, mime types
  Prefs.kt            settings and sort order
  Ui.kt               dialogs, bottom sheets, insets
```
