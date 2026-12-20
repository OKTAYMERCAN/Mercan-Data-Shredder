# Mercan Data Shredder

Kotlin + Jetpack Compose Android utility for best-effort file overwriting.

## Build
Requires JDK 17 and Android SDK 35. Open in Android Studio or run `gradle assembleDebug`.

## Included in this initial build
- Android Storage Access Framework file selection
- Zero fill, one fill, random data, 3-pass and 7-pass overwrite modes
- Progress, bytes written, elapsed time and approximate throughput
- Cancel operation
- GitHub Actions debug APK build

## Limitations
The selected document provider must support writable file descriptors. This app cannot verify physical NAND-cell erasure. Flash wear-leveling, controller remapping, TRIM, snapshots and backups are outside its control. Root mode, free-space wiping, persistent operation history, pause/resume and TXT reports are not implemented in this initial version. Back up files before testing; overwriting is destructive.
