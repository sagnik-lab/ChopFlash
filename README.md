# ChopFlash

Android Kotlin flashlight app with chop gesture, manual torch control, strobe interval and Material Components UI.

## GitHub Codespaces: create your permanent signing key

Run in the Codespaces terminal:

```bash
keytool -genkeypair -v -keystore chopflash-release.jks -alias chopflash -keyalg RSA -keysize 2048 -validity 10000
```

Choose and securely save the keystore password and key password. Then encode the keystore:

```bash
base64 -w 0 chopflash-release.jks > keystore-base64.txt
cat keystore-base64.txt
```

Copy the entire output. Never commit the `.jks` file or `keystore-base64.txt`.

## Add GitHub Actions secrets

Repository → Settings → Secrets and variables → Actions → New repository secret.

Create these four secrets:

- `CHOPFLASH_KEYSTORE_BASE64`: complete Base64 output
- `CHOPFLASH_KEYSTORE_PASSWORD`: keystore password
- `CHOPFLASH_KEY_ALIAS`: `chopflash` (or the alias you chose)
- `CHOPFLASH_KEY_PASSWORD`: key password

## Manual build

1. Open the repository's Actions tab.
2. Select **Build signed ChopFlash APK**.
3. Click **Run workflow**.
4. Choose `release` for the privately signed release APK, or `debug` for a debug APK.
5. Download the `ChopFlash-armv7a` artifact from the completed run.

The downloaded ZIP contains `ChopFlash-armv7a.apk` directly at its root.

The workflow only has `workflow_dispatch`, so pushes do not trigger builds.

## Signing-key backup

Download and keep `chopflash-release.jks` in at least two secure, private backup locations. Keep both passwords separately safe. Do not put the keystore or passwords in the repository, issue tracker, or chat.

## ABI note

The app has no native libraries. `armeabi-v7a` is configured as requested, but Kotlin/Java bytecode itself is not limited to 32-bit ARM.
