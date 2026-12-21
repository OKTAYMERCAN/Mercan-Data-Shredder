# 🪸 Mercan Data Shredder

![Platform](https://img.shields.io/badge/platform-Android-green.svg)
![Language](https://img.shields.io/badge/language-Kotlin-purple.svg)
![UI](https://img.shields.io/badge/UI-Jetpack%20Compose-blue.svg)
![Version](https://img.shields.io/badge/version-1.0-blueviolet.svg)
![License](https://img.shields.io/badge/license-GPL--3.0-green.svg)

**Mercan Data Shredder** is an Android utility for best-effort file overwriting and selected-folder free-space filling. It is written in Kotlin and uses Jetpack Compose for its interface.

> **Important:** This application does not provide certified or guaranteed sanitization of SSD, eMMC, UFS, SD cards or other flash storage. Read the limitations and warnings below before using it.

## ⬇️ Download

Get the APK from the [GitHub Releases page](https://github.com/OKTAYMERCAN/Mercan-Data-Shredder/releases/latest).

The **v1.0** build is a **debug APK** intended for testing. It is not a production-signed Android release. Android may show an installation warning because the APK is not signed with a public distribution certificate.

### SHA-256 (v1.0 debug APK)

\`\`\`text
b92be72bd733c82f070d4b1c459dfa93820502fa2de665b1a610a8153c573822  app-debug.apk
\`\`\`

Verify on Linux / macOS:

\`\`\`bash
sha256sum -c SHA256SUMS.txt
# macOS alternative:
shasum -a 256 -c SHA256SUMS.txt
\`\`\`

Verify on Windows PowerShell:

\`\`\`powershell
Get-FileHash .\app-debug.apk -Algorithm SHA256
\`\`\`

## 🚀 Key Features

* ✅ **File selection:** Select files through Android's Storage Access Framework.
* ✅ **Overwrite patterns:** Zero fill, one fill, random data and named multi-pass profiles.
* ✅ **Preconfigured profiles:** NIST SP 800-88 Clear-style single pass, legacy DoD-style, HMG IS5 Enhanced-style, AFSSI-style, NAVSO-style, BSI VSITR, RCMP OPS-II-style, Schneier-style and Gutmann-inspired profiles.
* ✅ **Custom profiles:** Combine available patterns and configure repeat counts.
* ✅ **Selected-folder free-space fill:** Write temporary data into a user-selected shared-storage folder while preserving a safety reserve.
* ✅ **Progress information:** Bytes written, elapsed time and approximate throughput.
* ✅ **Cancellation:** Cancel an active operation.
* ✅ **Settings:** Light, dark and OLED themes; English and Turkish interface; experimental root-status detection.
* ✅ **About screen:** Developer attribution, project license, dependency attributions and repository links.

**Method naming note:** Some profiles are explicitly *style* approximations, not certified or exact implementations of the named historical procedures. The Gutmann option is Gutmann-inspired, not a claim of a canonical 35-pass implementation. NIST SP 800-88 is guidance with media-dependent Clear, Purge and Destroy concepts; it should not be interpreted as a universal fixed-pass recipe.

## ⚠️ Important warnings and limitations

* **Back up first.** Overwriting is destructive and may permanently destroy the selected data. Verify the selected files and destination before starting.
* **No physical flash-cell guarantee.** Wear-leveling, over-provisioning, controller remapping, garbage collection and TRIM can leave old physical NAND pages outside the application's control. Rewriting a logical file does not prove that every previous physical copy has been erased.
* **Scoped storage applies.** Android permissions and the selected document provider determine which files and folders the app can access. The app cannot erase Android system partitions, other apps' private data or inaccessible storage.
* **Free-space filling is not device sanitization.** It operates only within the selected accessible folder and cannot cover all unallocated or remapped physical storage.
* **Root mode is experimental.** The current root check only tests whether \`su\` can report the current identity. It does not run a privileged erase or hardware-sanitization command.
* **SD cards and flash media:** The app cannot guarantee sanitization of SD cards, eMMC, UFS or SSD media. Use the device manufacturer's supported sanitize/secure-erase procedure or an appropriate hardware-level process when assurance is required.
* **No certification or audit claim.** This project is a best-effort utility, not a certified data-sanitization product. Do not rely on it as the sole method for regulated, legal, forensic or high-assurance data destruction.
* **Debug build:** v1.0 is distributed as a debug APK for testing. It is not a production release signature.

## 📝 Changelog — v1.0

* Added Android file selection using the Storage Access Framework.
* Added file overwrite and selected-folder free-space filling workflows.
* Added built-in overwrite profiles and custom profile configuration.
* Added progress, bytes-written, elapsed-time and throughput information, plus cancellation.
* Added persistent theme and language settings.
* Added experimental root-status check and related limitations notice.
* Added About section with developer, GPL-3.0 and third-party dependency attributions.
* Unified application title and set version to 1.0.
* Added GitHub Actions builds for debug and release variants.

## 🛠️ Build from source

Requirements: JDK 17, Android SDK 35 and Gradle 8.9 (the CI workflow uses these toolchain versions).

\`\`\`bash
gradle assembleDebug
gradle assembleRelease
\`\`\`

Debug APK output:

\`\`\`text
app/build/outputs/apk/debug/app-debug.apk
\`\`\`

The unsigned release APK is not suitable for distribution until it is signed with the developer's release key.

## 📄 License and attribution

The application source code is licensed under **GNU General Public License v3.0**. See [LICENSE](LICENSE).

The project uses AndroidX / Jetpack Compose and Kotlin components, which retain their respective upstream licenses (including Apache License 2.0). Third-party dependency licenses are not replaced by the application's GPL-3.0 license.

Copyright (C) 2026 Oktay Mercan  
[Source repository](https://github.com/OKTAYMERCAN/Mercan-Data-Shredder)

---
AI-assisted development.
