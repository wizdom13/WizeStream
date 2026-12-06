# Release workflow supply-chain controls

The stable and nightly signing/publication workflows pin every directly referenced GitHub
Action to a full upstream commit SHA. Each comment records the previously selected upstream
release/tag. Pins were resolved from the official upstream repositories on 2026-12-06;
this change does not upgrade the selected action versions intentionally.

Review upstream release notes, the exact commit and its action entry point before changing
a pin. Do not substitute a mutable major tag. CI's Python validation checks the direct action
references and disabled checkout credential persistence in both workflows.

The checkout token is not persisted in the local Git configuration. Existing release APIs
still use their explicit workflow permissions or configured publication credentials.

This is an initial hardening step, not a complete supply-chain audit. An action's transitive
dependencies, Gradle artifacts, repository configuration, Android toolchain downloads and
other workflows still require separate review. The Gradle wrapper already specifies its
distribution SHA-256. Dependency verification metadata and an appropriate vulnerability
review policy must be evaluated without destabilizing the plugin SDK or reproducible builds.

Do not test the release path by publishing an unrequested release. Use the existing
artifact-only release workflow when separately authorized and verify the resulting APK
identity, signing certificate and reproducibility.
