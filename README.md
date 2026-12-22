# morphi-patches

Empty Morphe patch project for future patches.

## Build locally

```powershell
./gradlew :patches:buildAndroid
```

The generated patch bundle is written to `patches/build/libs/`.

## GitHub Actions

Every push, pull request, and manually dispatched run builds the patch bundle. The workflow uses the repository's `GITHUB_TOKEN` to read Morphe packages from GitHub Packages.
