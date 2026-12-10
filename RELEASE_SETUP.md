# Release and signing

This repository is authorized for stable releases for every completed update. Keep the application ID fixed; increase both versionName and versionCode for each stable update. Never reuse or replace an existing tag or release asset.

## One-time signing initialization

1. Add repository Actions secret `SOOP_SIGNING_PASSPHRASE`: a unique randomly generated passphrase of at least 32 characters. Keep a recoverable copy in the owner's password manager. Do not put its value in chat, source, workflow inputs, logs, or artifacts.
2. Run `Initialize permanent signing identity` on `main`. It refuses to run if a key, certificate pin, or release already exists. The private key is generated on the hosted runner and only its AES256-encrypted PKCS12, public certificate, and certificate SHA256 are committed.
3. Bootstrap explicitly dispatches `Stable Android release` on `main` after preserving the encrypted key. Ordinary GitHub-token pushes alone do not recursively start workflows. If dispatch fails, rerun `Stable Android release` on `main`; never regenerate the signing key.

Subsequent releases decrypt the same keystore. Missing or wrong secret, missing encrypted keystore, mismatching certificate, changed application ID, or nonincreasing versionCode fails before publication. No debug-key or newly generated-key fallback is allowed. Plaintext signing material is confined to the runner temporary directory and removed in an always-run cleanup step.

The encrypted key in Git and secret/passphrase backup together preserve recovery. Losing the passphrase makes the encrypted backup unusable. Existing APK signatures and the pinned certificate fingerprint protect the update lineage.

## Local verification and remote signing

Normal updates use `Sign verified local APK` (`.github/workflows/sign-prebuilt.yml`). Build and test the exact candidate locally with the checked-in Gradle wrapper. Run `testDebugUnitTest`, `lintRelease`, `assembleRelease`, and `assembleDebugAndroidTest` as applicable. Runtime checks run on an available local Android runtime; unavailable device checks are reported separately. The signing workflow never rebuilds the APK or starts an emulator.

Preserve the verified unsigned APK at `.ci/prebuilt/unsigned.apk` and its `.ci/prebuilt/build-input.json` in a task-specific `build-input/...` Git ref. The input commit must be a direct child of the canonical source commit, and the manifest must contain:

```json
{
  "schema": "soop-prebuilt-v1",
  "source_sha": "<40-character canonical source commit>",
  "source_tree": "<40-character canonical source tree>",
  "unsigned_sha256": "<64-character unsigned APK SHA-256>",
  "package": "com.shaterguy.soopdownloader",
  "version": "<X.Y.Z>",
  "version_code": 8,
  "certificate_sha256": "9149386260014a262edd345f726dbc9443e434757a2ff1ab494424fbbf872cb4"
}
```

Use the actual version code of the candidate. Never copy signed APKs into this input path. Dispatch `sign-prebuilt.yml` on `main` with the immutable `input_commit` and full `unsigned_sha256`, after verifying the candidate and reading back the canonical source SHA. The owner `shaterguy` is the allowed dispatch and rerun actor; the workflow is restricted to this repository and `main`. Inputs enter shell scripts only through environment variables and are validated before use.

The runner checks input source commit/tree, APK digest and unsigned status, package and version, the fixed certificate, increasing stable version/code, and absence of an existing release/tag. It restores the existing encrypted signing key only in runner temporary storage, signs the same local build, verifies the output, publishes the signed APK, and downloads it again to compare its bytes. `build-identity.txt` records source/tree, input commit, unsigned and signed SHA-256, version/package/certificate, and signing run/attempt. Plaintext signing material is removed in an always-run cleanup step.

The older `Stable Android release` workflow remains a documented emergency full-build path. Its emulator execution is not the normal update path; use it only when the current request explicitly requires that remote runtime. Do not trigger it with a marker commit during normal locally verified releases.

The GitHub connector supports source/ref operations and workflow reads. The authorized Termux GitHub CLI provides native file upload and workflow dispatch when needed; use it through DriveWorker. Missing credentials or signing prerequisites must be resolved in the existing authorized connection, without exporting production keys or creating a new signing identity.

