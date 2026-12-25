# morphi-patches

Patches for use with Morphe. Use them only on apps you own or may modify.

| Patch | Apps | Default |
| --- | --- | --- |
| **Data Explorer agent** | Any app | Off; select it yourself |

## Data Explorer agent

Lets Data Explorer on the same phone show, edit, back up and restore the private
files of the patched app, also while that app is closed. It adds components to
the manifest and one small package of classes. The app's own code is not changed,
so it does not matter what the app was built with.

| Option | Default | Meaning |
| --- | --- | --- |
| `allowChanges` | `true` | Supports editing, restoring and stopping the app. Data Explorer still starts read-only for each app. |
| `explorerCertificate` | The author's build | SHA-256 of the certificate that signed your Data Explorer. Only that build can connect while the app is closed. Empty: connect only while the app is open. |

To find the certificate, copy the SHA-256 digest that this prints:

```powershell
apksigner verify --print-certs app-release.apk
```

### Limits

- Needs Android 10 or later to connect.
- A patched app has a new signature. The original must be removed first, **which
  deletes its data**, and sign-in, maps or push services can stop working.
- Signature, integrity, licence and anti-cheat checks are not bypassed.
- Patch the original APK. An APK that already contains the agent is refused.
- APKs without any resources cannot be patched, because Morphe cannot rebuild them.

## Build locally

```powershell
./gradlew :patches:buildAndroid
```

The generated patch bundle is written to `patches/build/libs/`. The agent is in
`extensions/extension`, the patch in `patches/src/main/kotlin`.

Try it with Morphe's desktop tool:

```powershell
java -jar morphe-desktop.jar patch -p patches/build/libs/patches-0.1.0.mpp -e "Data Explorer agent" app.apk
```

If signing fails with `JCE cannot authenticate the provider BC`, use an OpenJDK
build such as the one in Android Studio instead of Oracle Java.

## GitHub Actions

Every push, pull request, and manually dispatched run builds the patch bundle. The workflow uses the repository's `GITHUB_TOKEN` to read Morphe packages from GitHub Packages.
