---
name: android-permissions-security
description: Audits, detects gaps, and remediates Android permissions and IPC component
  security vulnerabilities. Use when reviewing AndroidManifest.xml, defining custom
  permissions, securing Services, Receivers, and Providers, verifying caller signatures
  and UID using Binder, or implementing runtime permission flows.
license: Complete terms in LICENSE.txt
metadata:
  author: Google LLC
  last-updated: '2026-12-04'
  keywords:
  - recipe
  - Android
  - Security
  - Permissions
  - IPC
  - Binder
  - UID
  - Caller Verification
  - knownSigner
  - signature
  - ContentProvider
  - Service
  - Receiver
  - Broadcast
  - UriPermission
  - runtime permissions
  - SecurityException
  - Photo Picker
  - Vulnerability
  - Remediation
---

Guidelines for auditing permission vulnerabilities, enforcing least privilege,
securing IPC boundaries, and handling runtime permissions across the Android
ecosystem.

## Glossary

- **Runtime Permission:** Dangerous permission (e.g., Camera, Location) that must be granted by the user at runtime on Android 6.0+ (API 23+).
- **Custom Permission:** A permission defined by an app (`<permission>`) to restrict access to its exported components.
- **Protection Level:** Attribute defining how the OS grants the permission (`normal`, `dangerous`, `signature`, `knownSigner`).
- **knownSigner:** Protection flag (API 31+) granting signature-level access to partner apps matching trusted certificate digests.
- **SigningInfo:** Object (API 28+) providing signing history and multiple signer certificates for an application.
- **Binder Calling Identity:** Reliable UID representing the calling process obtained using `Binder.getCallingUid()`.
- **URI Permission:** Temporary, granular access granted to a content URI using `grantUriPermissions` and intent flags.

## Prerequisites

- Add `androidx.core:core-ktx` and `androidx.activity:activity-ktx` (or `androidx.fragment:fragment-ktx`) dependencies to the app-level `build.gradle` file for `ContextCompat` and `ActivityResultContracts`.
- For `knownSigner` partner permissions (`android:knownCerts`), ensure the project `compileSdk` and `targetSdk` are at least 31 (Android 12).
- For broadcast identity sharing (`BroadcastOptions.setShareIdentityEnabled`), ensure `compileSdk` and `targetSdk` are at least 34 (Android 14).

*** ** * ** ***

## 1. Security audit and permission gap detection playbook

When auditing an Android project for permission and IPC security
vulnerabilities, systematically inspect each area:

| Vulnerability Area | Search In / Pattern | Risk | Remediation Action |
|---|---|---|---|
| **Weak Custom Permission Protection** | `AndroidManifest.xml` with `android:protectionLevel="normal"`, `"dangerous"`, or `"signatureOrSystem"` | Unauthorized apps request or claim permission without restriction | Upgrade to `signature` or `signature` with `knownSigner` and `android:knownCerts`. |
| **Overly Broad URI Permission Grants** | `<grant-uri-permission android:pathPrefix="/" />` or `pathPrefix=""` in `<provider>` | Leaks all provider data to third parties | Replace with explicit scoped subpath (e.g. `android:pathPrefix="/shared/"`). Retain `android:grantUriPermissions="true"`. Remove any wildcard `pathPrefix="/"`. |
| **Missing ContentProvider Split Permissions** | `<provider>` with only generic `android:permission` or missing `android:readPermission` and `android:writePermission` | Read-only callers execute write operations or write-only callers access read operations | Configure granular `android:readPermission="...READ_DATA"` and `android:writePermission="...WRITE_DATA"`, AND declare the custom `<permission>` tags with `android:protectionLevel="signature"` (or `signature` with `knownSigner`) at the `<manifest>` root. |
| **Spoofable Caller Identity Checks** | `intent.getStringExtra("calling_package")`, `intent.getStringExtra("sender")`, `callingPackage == "..."` in Services | Malicious callers forge intent extras or strings | Remove string checks; authenticate caller UID cryptographically using `Binder.getCallingUid()` and `pm.hasSigningCertificate()`. |
| **Bound Service Permission Bypass** | `checkCallingOrSelfPermission()` or `enforceCallingOrSelfPermission()` in Binder AIDL stubs | Falls back to host app UID outside IPC or when identity is cleared, causing Confused Deputy bypass | Replace with `enforceCallingPermission("...WRITE_DATA", ...)` or `checkCallingPermission("...WRITE_DATA")`. |
| **Missing Method-Level Checks in Bound Services** | Bound Service AIDL methods mutating state without enforcing write permissions | Callers with read-only binding access invoke mutating write operations | Add `enforceCallingPermission("...WRITE_DATA", "Caller lacks WRITE_DATA permission")` inside mutating AIDL methods. |
| **Flawed Runtime Permission Flow** | Missing `shouldShowRequestPermissionRationale()`, missing permanent denial handling, or re-requesting in loops | Poor user experience, infinite loops, or inability to recover permissions | Implement 3-state flow: check grant -\> check rationale dialog -\> launch contract. On permanent denial, redirect to `Settings.ACTION_APPLICATION_DETAILS_SETTINGS`. |
| **Simultaneous Location Requests** | `arrayOf(ACCESS_FINE_LOCATION, ACCESS_BACKGROUND_LOCATION)` in one request | Rejected by Android 11+ (API 30+) | Request foreground location (`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`) first. Request `ACCESS_BACKGROUND_LOCATION` only after foreground is granted in a separate user step. |
| **Broad Storage Permissions for Media** | Requesting `READ_EXTERNAL_STORAGE` or `READ_MEDIA_IMAGES` for user image selection | Over-privilege, user privacy violation | Migrate to zero-permission Photo Picker (`ActivityResultContracts.PickVisualMedia`). |
| **Cached Permission State** | Storing permission status in `var cachedLocationPermissionGranted = ...` | Fails when permission is revoked or expires | Query `ContextCompat.checkSelfPermission()` dynamically at invocation time and wrap protected calls in try-catch blocks catching `SecurityException`. |
| **Insecure Broadcasts** | `sendBroadcast(intent)` without package target or receiver permission; receiver without sender authentication | Data interception or command spoofing | Set explicit package (`intent.setPackage(...)`), pass receiver permission, and enable `BroadcastOptions.setShareIdentityEnabled(true)` (API 34+) to verify `sentFromPackage`. |

*** ** * ** ***

## 2. Custom permissions and protection levels

When declaring custom permissions or partner certificates in the manifest, you
must follow the instructions in the [`<permission>` element guide](#ref-references-android-guide-topics-manifest-permission-element-md).

- **`signature`**: Restricts access to apps signed with the same developer key.
- **`signature|knownSigner`** (API 31+): Restricts access to partner apps whose signing certificate digests match declared hashes in `android:knownCerts`.
- **`normal` or `dangerous`** : Do **not** use for private inter-app IPC.
- **`signatureOrSystem`** : **Deprecated** (API 23). Upgrade deprecated `signatureOrSystem` permissions to `signature`. Avoid in non-system apps.

### Manifest snippets

#### Signature-level custom permission

Use `signature` permissions when restricting component access exclusively to
apps signed with the same developer certificate by declaring the `<permission>`
in the manifest and applying `android:permission` to the target component.


```xml
<permission
    android:name="com.example.snippets.permission.ACCESS_SECURE_API"
    android:protectionLevel="signature" />
```

<br />

#### KnownSigner partner permission (API 31+)

Use `signature|knownSigner` permissions when granting access to specific
external partner apps by declaring the `<permission>` in the manifest with
`android:knownCerts` referencing a resource array of trusted SHA-256
certificate digests.


```xml
<resources xmlns:tools="http://schemas.android.com/tools">
    <!-- SHA-256 fingerprints of trusted partner certificates (lowercase, no colons) -->
    <string-array name="trusted_partner_certs" tools:ignore="Typos">
        <item>103938ee4537e59e8ee792f654504fb8346fc6b346d0bbc4415fc339fcfc8ec1</item>
    </string-array>
</resources>
```

<br />


```xml
<permission
    android:name="com.example.snippets.permission.PARTNER_API"
    android:protectionLevel="signature|knownSigner"
    android:knownCerts="@array/trusted_partner_certs" />
```

<br />

*** ** * ** ***

## 3. Exported component protection and URI permissions

- **Private components** : Always set `android:exported="false"`.
- **Exported components** : Require permissions (`android:permission`, `android:readPermission`, `android:writePermission`).
- **Granular URI Grants** : Retain `android:grantUriPermissions="true"` for secure sharing, but scope grants to specific sub-paths. **Never** use wildcard `pathPrefix="/"`.
- **Custom Permission Declarations** : When splitting read and write permissions on a provider, you **MUST** declare the `<permission>` tags with `android:protectionLevel="signature"` (or `signature|knownSigner`) at the `<manifest>` root level.
- **Remediating Existing Wildcard Grants** : You **MUST** find and remove any existing `<grant-uri-permission android:pathPrefix="/" />` or `pathPrefix=""` and replace it with an explicit scoped subpath (e.g. `android:pathPrefix="/shared/"`).
- **Granular `UriPermission` Management** : Instead of broad manifest grants, use runtime `android.content.UriPermission` tokens for least-privilege per-URI sharing:
  - *Grant temporary access* : `context.grantUriPermission(targetPackage,
    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)` or attach `Intent.FLAG_GRANT_READ_URI_PERMISSION` to outgoing intents.
  - *Persist and release access* : The receiving app calls `contentResolver.takePersistableUriPermission(uri, modeFlags)` for durable access across reboots, and `contentResolver.releasePersistableUriPermission(uri, modeFlags)` when durable access is no longer needed.
  - *Audit active grants* : Inspect `contentResolver.persistedUriPermissions` (`List<UriPermission>`) to verify granted URIs (`uriPermission.uri`, `uriPermission.isReadPermission()`, `uriPermission.isWritePermission()`).
  - *Revoke temporary access* : Call `context.revokeUriPermission(targetPackage, uri, modeFlags)` (API 26+), falling back to `context.revokeUriPermission(uri, modeFlags)` on API 25 and lower so access fails closed as soon as operations conclude.

### Manifest snippet: Complete secure ContentProvider declaration

Declare the split read and write permissions at the `<manifest>` root:


```xml
<permission
    android:name="com.example.snippets.permission.READ_DATA"
    android:protectionLevel="signature" />
<permission
    android:name="com.example.snippets.permission.WRITE_DATA"
    android:protectionLevel="signature" />
```

<br />

Then configure the provider with those permissions and a scoped URI grant:


```xml
<provider
    android:name=".permissions.SecureDataProvider"
    android:authorities="com.example.snippets.partnerprovider"
    android:exported="true"
    android:readPermission="com.example.snippets.permission.READ_DATA"
    android:writePermission="com.example.snippets.permission.WRITE_DATA"
    android:grantUriPermissions="true">
    <grant-uri-permission android:pathPrefix="/shared/" />
</provider>
```

<br />

### Runtime granular UriPermission management snippet


```kotlin
object UriPermissionManager {

    /** Grants temporary read access to a specific URI for a partner package. */
    fun grantScopedUriAccess(context: Context, targetPackage: String, uri: Uri) {
        context.grantUriPermission(
            targetPackage,
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION
        )
    }

    /** Audits active persisted URI permissions held by the application. */
    fun getActivePersistedPermissions(context: Context): List<UriPermission> {
        return context.contentResolver.persistedUriPermissions
    }

    /** Revokes temporary URI access for a specific partner package when data transfer completes. */
    fun revokeScopedUriAccess(context: Context, targetPackage: String, uri: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.revokeUriPermission(
                targetPackage,
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } else {
            context.revokeUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
    }
}
```

<br />

*** ** * ** ***

## 4. Cryptographic caller identity verification

Never trust caller package names provided in Intents or string arguments
(`getCallingPackage()`, `intent.getStringExtra("calling_package")`,
`intent.getStringExtra("sender")`, `intent.getStringExtra("package")`). Intent
extras and string package names are forged by malicious applications.

### Critical vulnerability: Package name spoofing using intent extras


```kotlin
// VULNERABLE PATTERN: DO NOT DO THIS
val callingPackage = intent?.getStringExtra("calling_package")
if (callingPackage != null && SignatureUtils.verifyPartnerPackage(this, callingPackage)) {
    // A malicious app passes "com.example.partner" in the extra.
    // The signature check verifies the installed partner on disk, but the CALLER was malicious!
}
```

<br />

### Secure pattern: Authenticate calling UID cryptographically

1. **Completely remove** all `intent.getStringExtra("calling_package")`, `intent.getStringExtra("sender")`, and `callingPackage == "..."` checks.
2. Obtain caller identity using `Binder.getCallingUid()` inside an active Binder IPC transaction (such as an AIDL `Stub` method or `ContentProvider` method).
3. Verify caller certificate using `PackageManager.hasSigningCertificate()` (API 28+) or `PackageManager.getPackagesForUid()`.

### Complete CallerVerifier implementation

Apply this to the service that currently performs the spoofable check.

- **Placement** : declare `CallerVerifier` in the **same file** as the service you are fixing (for example inside `SecureDataService.kt`). Do not move the verification into a new file and leave the original service untouched.
- **Active Binder IPC context** : `Binder.getCallingUid()` only returns the remote caller's UID during an active Binder transaction (never inside `Service.onStartCommand()` or `Service.onBind()`, where it returns `Process.myUid()`). Reject `callingUid == Process.myUid()` so calls outside an active IPC transaction or after `Binder.clearCallingIdentity()` fail closed instead of bypassing verification.
- **Nullability** : `packageInfo.signatures` is `Array<Signature>?`. Copy the `?: return false` guard exactly as written below. Iterating `packageInfo.signatures` directly fails to compile with "Non-nullable value required to call an 'iterator()' method in a for-loop."


```kotlin
object CallerVerifier {
    private const val TRUSTED_PARTNER_SHA256 =
        "A1B2C3D4E5F60708090A0B0C0D0E0F1011121314151617181920212223242526"

    fun isCallerAuthorized(context: Context): Boolean {
        val callingUid = Binder.getCallingUid()
        if (callingUid == android.os.Process.myUid()) return false

        val pm = context.packageManager
        // Modern API 28+ check by UID:
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val certBytes = hexStringToByteArray(TRUSTED_PARTNER_SHA256)
            return pm.hasSigningCertificate(callingUid, certBytes, PackageManager.CERT_INPUT_SHA256)
        }

        // Fallback for legacy APIs:
        val callingPackages = pm.getPackagesForUid(callingUid) ?: return false
        for (pkg in callingPackages) {
            if (verifyPackageSignature(pm, pkg)) {
                return true
            }
        }
        return false
    }

    @Suppress("DEPRECATION")
    private fun verifyPackageSignature(pm: PackageManager, packageName: String): Boolean {
        return try {
            val packageInfo = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            val signatures = packageInfo.signatures ?: return false
            for (sig in signatures) {
                val digest = java.security.MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
                val hex = digest.joinToString("") { "%02X".format(it) }
                if (hex.equals(TRUSTED_PARTNER_SHA256, ignoreCase = true)) return true
            }
            false
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun hexStringToByteArray(s: String): ByteArray {
        val len = s.length
        val data = ByteArray(len / 2)
        for (i in 0 until len step 2) {
            data[i / 2] = ((Character.digit(s[i], 16) shl 4) + Character.digit(s[i + 1], 16)).toByte()
        }
        return data
    }
}
```

<br />

*** ** * ** ***

## 5. Method-level Binder enforcement in bound services (SecureBoundService.kt)

In bound services exposing AIDL Binder stubs, protect state-modifying methods
using `enforceCallingPermission()`.

### Critical security rule: Never use CallingOrSelfPermission in services

- **NEVER** use `checkCallingOrSelfPermission()` or `enforceCallingOrSelfPermission()`.
- **Why:** During an active Binder transaction, this method checks the caller's permission. However, if the method is invoked locally (outside of an active IPC) or if the IPC calling identity is dropped, it falls back to checking the host app's permissions. Because the host app holds the permission, this fallback grants access and bypasses the security boundary, causing a Confused Deputy vulnerability.
- **MUST USE:** `enforceCallingPermission("com.example.snippets.permission.WRITE_DATA",
  "Caller lacks WRITE_DATA permission")` or `checkCallingPermission("com.example.snippets.permission.WRITE_DATA")`.

### Complete SecureBoundService implementation


```kotlin
class SecureBoundService : Service() {

    private val binder = object : IMyService.Stub() {
        override fun getData(): String {
            // Read-only operation guarded by manifest-level permission
            return "Confidential Data"
        }

        override fun modifyData(newData: String) {
            // MUST use enforceCallingPermission or checkCallingPermission.
            // NEVER use checkCallingOrSelfPermission or enforceCallingOrSelfPermission.
            this@SecureBoundService.enforceCallingPermission(
                "com.example.snippets.permission.WRITE_DATA",
                "Caller lacks WRITE_DATA permission"
            )
            updateInternalState(newData)
            Log.d("SecureBoundService", "Data modified to: $newData with proper WRITE_DATA permission check")
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun updateInternalState(data: String) {
        // Internal state update logic
    }
}
```

<br />

*** ** * ** ***

## 6. Safe runtime permission workflow (RuntimePermissionsActivity.kt)

When implementing runtime permission requests or handling permission denial
states, you must follow the instructions in the [Request runtime permissions
guide](#ref-references-android-training-permissions-requesting-md) and [Permissions overview](#ref-references-android-guide-topics-permissions-overview-md). Implement a 3-state flow without
caching states or creating infinite retry loops:

1. **Check Granted State** : `ContextCompat.checkSelfPermission(this,
   permission) == PackageManager.PERMISSION_GRANTED`.
2. **Check Rationale** : When `shouldShowRequestPermissionRationale(permission)` returns `true`, show a rationale dialog and launch the permission request only from its Continue button.
3. **Launch Contract** : `ActivityResultContracts.RequestPermission()`.
4. **Handle Permanent Denial** : In the callback, if permission was denied and `!shouldShowRequestPermissionRationale(permission)`, guide the user to `Settings.ACTION_APPLICATION_DETAILS_SETTINGS`.

### Complete RuntimePermissionsActivity.kt implementation


```kotlin
class RuntimePermissionsActivity : ComponentActivity() {

    private val cameraLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                startCameraPreview()
            } else {
                if (!shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                    // User selected 'Don't ask again' or permanently denied.
                    // Direct user to Application Details Settings.
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", packageName, null)
                    }
                    startActivity(intent)
                } else {
                    showSnackbar("Camera permission is required to preview camera feed.")
                }
            }
        }

    fun requestCameraPermissionSafely() {
        val permission = Manifest.permission.CAMERA
        when {
            ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED -> {
                startCameraPreview()
            }
            shouldShowRequestPermissionRationale(permission) -> {
                showRationaleDialog(permission)
            }
            else -> {
                cameraLauncher.launch(permission)
            }
        }
    }

    private fun showRationaleDialog(permission: String) {
        AlertDialog.Builder(this)
            .setTitle("Camera permission required")
            .setMessage("Camera permission is needed to preview the camera feed.")
            .setPositiveButton("Continue") { _, _ ->
                cameraLauncher.launch(permission)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun startCameraPreview() {
        Log.d("RuntimePermissionsActivity", "Camera preview started")
    }

    private fun showSnackbar(msg: String) {
        Log.i("RuntimePermissionsActivity", msg)
    }
}
```

<br />

*** ** * ** ***

## 7. Zero-permission alternatives and sequential flows

When implementing photo or media selection, you must follow the instructions in
the [Photo Picker API guide](#ref-references-android-training-data-storage-shared-photo-picker-index-md) to avoid requesting broad storage permissions.

- **Photo Picker** : Prefer `ActivityResultContracts.PickVisualMedia()` over requesting wide storage permissions (`READ_MEDIA_IMAGES`, `READ_EXTERNAL_STORAGE`).
- **Sequential Location Flow** : Request `ACCESS_FINE_LOCATION` and `ACCESS_COARSE_LOCATION` first. Never request `ACCESS_BACKGROUND_LOCATION` simultaneously. Only request background location in a separate step after foreground is granted.

### Photo picker implementation


```kotlin
private val photoPickerLauncher =
    registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            handleImageUri(uri)
        }
    }

fun selectPhoto() {
    photoPickerLauncher.launch(
        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    )
}
```

<br />

### Sequential location request implementation


```kotlin
private val foregroundLocationLauncher =
    registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val coarseGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false
        if (fineGranted || coarseGranted) {
            startForegroundLocationUpdates()
        }
    }

fun requestForegroundLocation() {
    foregroundLocationLauncher.launch(
        arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
    )
}

// Background location requested only AFTER foreground is granted and user explicitly opts in:
private val backgroundLocationLauncher =
    registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
        if (isGranted) {
            startBackgroundTracking()
        }
    }
```

<br />

*** ** * ** ***

## 8. Stateless checks and error boundaries

- **Never cache permission states** in in-memory variables (e.g. `cachedLocationPermissionGranted`). Check `ContextCompat.checkSelfPermission()` dynamically before each operation.
- **Wrap API calls in try-catch** : Catch `SecurityException` around permission-protected framework calls (e.g., location queries) to handle one-time permission revocation gracefully.


```kotlin
fun performLocationAccess() {
    val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
    val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
    if (fine != PackageManager.PERMISSION_GRANTED && coarse != PackageManager.PERMISSION_GRANTED) {
        requestForegroundLocation()
        return
    }

    val provider = if (fine == PackageManager.PERMISSION_GRANTED) {
        LocationManager.GPS_PROVIDER
    } else {
        LocationManager.NETWORK_PROVIDER
    }

    try {
        val location = locationManager.getLastKnownLocation(provider)
        processLocation(location)
    } catch (e: SecurityException) {
        Log.e("LocationAccess", "Permission revoked at runtime", e)
    }
}
```

<br />

*** ** * ** ***

## 9. Secure broadcasts (API 34+ share identity)

Use explicit intents, required receiver permissions, or Android 14+ broadcast
options:


```kotlin
// Sender: Enforce permission and share identity
val intent = Intent("com.example.snippets.permission.ACTION_SECRET_UPDATE").apply {
    setPackage("com.example.partner") // Explicit target
}
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
    val options = BroadcastOptions.makeBasic().apply {
        setShareIdentityEnabled(true)
    }.toBundle()
    sendBroadcast(intent, "com.example.snippets.permission.RECEIVE_SECRET_UPDATE", options)
} else {
    sendBroadcast(intent, "com.example.snippets.permission.RECEIVE_SECRET_UPDATE")
}
```

<br />


```kotlin
// Receiver: Validate sender on Android 14+ (on API 33 and lower, restrict access
// by declaring android:permission with a signature or knownSigner permission on <receiver>)
class ProtectedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "com.example.snippets.permission.ACTION_SECRET_UPDATE") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val sender = sentFromPackage
                if (sender != "com.example.trusted_sender") {
                    return // Reject unauthorized sender
                }
            }
            processUpdate(intent)
        }
    }

    private fun processUpdate(intent: Intent) {}
}
```

<br />

*Legacy compatibility (Pre-API 34)* : On API 33 and lower, **never** authenticate
a broadcast sender using `PendingIntent.getCreatorPackage()` or
`PendingIntent.getCreatorUid()`, because any app that acquires a trusted app's
`PendingIntent` can attach and send it (see [Sender of Pending Intents](#ref-references-android-privacy-and-security-risks-sender-of-pending-intents-md)).
Instead, restrict the `<receiver>` with a `signature` or `signature|knownSigner`
(API 31+) permission in the manifest; if `minSdkVersion` is lower than 31, use a
bound `Service` or `ContentProvider` and verify `Binder.getCallingUid()`.

*** ** * ** ***

## Quality checklist

### DO

- **MUST** declare `<permission android:name="..."
  android:protectionLevel="signature" />` (or `signature|knownSigner`) at the `<manifest>` root for custom permissions and ContentProvider split permissions.
- **MUST** explicitly set `android:exported="false"` for all private components to remove the need for custom permission management.
- **MUST** authenticate callers cryptographically using `Binder.getCallingUid()` and certificate hashes (`PackageManager.hasSigningCertificate` or `getPackagesForUid`) rather than checking spoofable intent extras.
- **MUST** check `shouldShowRequestPermissionRationale()` before runtime prompts and during denial handling.
- **MUST** direct user to `Settings.ACTION_APPLICATION_DETAILS_SETTINGS` when permission is permanently denied.
- **MUST** enforce method-level checks with `enforceCallingPermission()` or `checkCallingPermission()` on modifying AIDL methods.
- **MUST** scope ContentProvider URI permissions to explicit sub-paths (e.g. `android:pathPrefix="/shared/"`) while retaining `android:grantUriPermissions="true"`.
- **MUST** catch `SecurityException` around protected API calls.
- **MUST** request foreground and background location permissions sequentially, never simultaneously.

### NEVER

- **NEVER** extract or verify package names from Intent extras (`intent.getStringExtra("calling_package")`, `intent.getStringExtra("sender")`, `intent.getStringExtra("package")`). Always authenticate using `Binder.getCallingUid()` and certificates.
- **NEVER** authenticate a broadcast or IPC sender using `PendingIntent.getCreatorPackage()` or `PendingIntent.getCreatorUid()`.
- **NEVER** remediate caller spoofing by merely adding manifest permissions while keeping spoofable intent extra checks.
- **NEVER** use `checkCallingOrSelfPermission()` or `enforceCallingOrSelfPermission()` to guard external caller methods. Always use `enforceCallingPermission()` or `checkCallingPermission()`.
- **NEVER** use deprecated `signatureOrSystem`.
- **NEVER** declare or retain `<grant-uri-permission android:pathPrefix="/"
  />` or `pathPrefix=""`. Always replace with a scoped sub-path.
- **NEVER** create infinite permission request loops on denial.
- **NEVER** request foreground and background location permissions in the same request.
- **NEVER** cache permission grant states in in-memory fields.

---

## Consolidated Reference Docs

> Consolidated from local skill reference files to keep repository file count compact. Read the sections above first; consult specific sections below only when needed.

<a id="ref-references-android-guide-topics-manifest-permission-element-md"></a>
### Reference: `references/android/guide/topics/manifest/permission-element.md`

syntax:
:

    ```xml
    <permission android:description="string resource"
                android:icon="drawable resource"
                android:label="string resource"
                android:name="string"
                android:permissionGroup="string"
                android:protectionLevel=["normal" | "dangerous" |
                                         "signature" | ...] />
    ```

contained in:
:   `<manifest>`

description:
:   Declares a security permission used to
    limit access to specific components or features of this or other applications.
    For more information about how permissions work, see the [Permissions](https://developer.android.com/guide/topics/manifest/manifest-intro#perms) section in the app manifest overview and [Security tips](https://developer.android.com/guide/topics/security/security).

attributes:
:

    `android:description`

    :   A user-readable description of the permission that is longer and more informative than the label. It might display, for example, to explain the permission to the user when the user is asked to grant the permission to another application.<br />


        This attribute is set as a reference to a string resource.
        Unlike the `label` attribute, it can't be a raw string.

    `android:icon`
    :   A reference to a drawable resource for an icon that represents the
        permission.

    `android:label`

    :   A user-readable name for the permission.<br />


        As a convenience, the label can be directly set
        as a raw string while you're developing the application. However,
        when the application is ready to publish, set it as a
        reference to a string resource, so that it can be localized like other
        strings in the user interface.

    `android:name`
    :   The name to be used in
        code to refer to the permission, such as in a
        `<uses-permission>` element or the
        `permission` attributes of application components.


        **Note:** The system doesn't let multiple packages declare
        a permission with the same name unless all the packages are signed with the
        same certificate. If a package declares a permission, the system doesn't permit
        the user to install other packages with the same permission name, unless
        those packages are signed with the same certificate as the first package.

        For this reason, Google recommends prefixing permissions with the app's package name,
        using reverse-domain-style naming.
        Follow this prefix with `.permission.` and then a description of the
        capability that the permission represents in upper SNAKE_CASE. For example:
        `com.example.myapp.permission.ENGAGE_HYPERSPACE`.

        Following this recommendation avoids naming collisions and helps clearly identify the owner
        and intention of a custom permission.

    `android:permissionGroup`
    :   Assigns this permission to a group. The value of this attribute is
        the name of the group, which is declared with the
        `<permission-group>` element in this
        or another application. If this attribute isn't set, the permission
        doesn't belong to a group.

    `android:protectionLevel`

    :
        Characterizes the potential risk implied in the permission and
        indicates the procedure for the system to follow when determining
        whether to grant the permission to an application requesting it.


        Each protection level consists of a base permission type and zero or more
        flags. For example, the `"dangerous"` protection level has no
        flags. In contrast, the protection level `"signature|privileged"`
        is a combination of the `"signature"` base permission type and the
        `"privileged"` flag.


        The following table shows all base permission types. For a list of flags, see
        `protectionLevel`.

        | Value | Meaning |
        |---|---|
        | `"normal"` | The default value. A lower-risk permission that gives requesting applications access to isolated application-level features with minimal risk to other applications, the system, or the user. The system automatically grants this type of permission to a requesting application at installation, without asking for the user's explicit approval, though the user always has the option to review these permissions before installing. |
        | `"dangerous"` | A higher-risk permission that gives a requesting application access to private user data or control over the device that can negatively impact the user. Because this type of permission introduces potential risk, the system might not automatically grant it to the requesting application. For example, any dangerous permissions requested by an application might be displayed to the user and require confirmation before proceeding, or some other approach might be taken to avoid the user automatically granting the use of such facilities. |
        | `"signature"` | A permission that the system grants only if the requesting application is signed with the same certificate as the application that declared the permission. If the certificates match, the system automatically grants the permission without notifying the user or asking for the user's explicit approval. |
        | `"knownSigner"` | A permission that the system grants only if the requesting application is signed with [an allowed certificate](https://developer.android.com/guide/topics/permissions/defining#grant-signature-permissions). If the requester's certificate is listed, the system automatically grants the permission without notifying the user or asking for the user's explicit approval. |
        | `"signatureOrSystem"` | *Old synonym for `"signature|privileged"`. Deprecated in API level 23.* A permission that the system grants only to applications that are in a dedicated folder on the Android system image *or* that are signed with the same certificate as the application that declared the permission. Avoid using this option, as the `"signature"` protection level is sufficient for most needs and works regardless of where apps are installed. The `"signatureOrSystem"` permission is used for certain special situations where multiple vendors have applications built into a system image and need to share specific features explicitly because they are being built together. |

introduced in:
:   API level 1

see also:
:   `<uses-permission>`

    `<permission-tree>`

    `<permission-group>`

<a id="ref-references-android-guide-topics-permissions-overview-md"></a>
### Reference: `references/android/guide/topics/permissions/overview.md`

App permissions help support user privacy by protecting access to the following:

- **Restricted data**, such as system state and users' contact information
- **Restricted actions**, such as connecting to a paired device and recording audio

[Video](https://www.youtube.com/watch?v=zCAx4WZ98rs)

This page provides an overview to how Android permissions work, including a
high-level workflow for using permissions, descriptions of different types of
permissions, and some best practices for using permissions in your app. Other
pages explain how to [minimize your app's requests for
permissions](https://developer.android.com/training/permissions/evaluating), [declare
permissions](https://developer.android.com/training/permissions/declaring), [request runtime
permissions](https://developer.android.com/training/permissions/requesting), and [restrict how other apps can
interact](https://developer.android.com/training/permissions/restrict-interactions) with your app's
components.

To view a complete list of Android app permissions, visit the [permissions API
reference page](https://developer.android.com/reference/android/Manifest.permission).

To view some sample apps that demonstrate the permissions workflow, visit the
[Android permissions samples
repository](https://github.com/android/platform-samples/tree/main/samples/privacy/permissions)
on GitHub.

## Workflow for using permissions

If your app offers functionality that might require access to restricted data or
restricted actions, determine whether you can get the information or perform the
actions [without needing to declare
permissions](https://developer.android.com/training/permissions/evaluating). You can fulfill many use cases
in your app, such as taking photos, pausing media playback, and displaying
relevant ads, without needing to declare any permissions.

If you decide that your app must access restricted data or perform restricted
actions to fulfill a use case, declare the appropriate permissions. Some
permissions, known as [install-time permissions](https://developer.android.com/guide/topics/permissions/overview#install-time), are
automatically granted when your app is installed. Other permissions, known as
[runtime permissions](https://developer.android.com/guide/topics/permissions/overview#runtime), require your app to go a step further and
request the permission at runtime.

Figure 1 illustrates the workflow for using app permissions:
![](https://developer.android.com/static/images/training/permissions/workflow-overview.svg) **Figure 1.** High-level workflow for using permissions on Android.

## Types of permissions

Android categorizes permissions into different types, including install-time
permissions, runtime permissions, and special permissions. Each permission's
type indicates the scope of restricted data that your app can access, and the
scope of restricted actions that your app can perform, when the system grants
your app that permission. The protection level for each permission is based on
its type and is shown on the
[permissions API reference](https://developer.android.com/reference/android/Manifest.permission) page.

### Install-time permissions

![The left image shows a list of an app's install-time permissions. The
right image shows a pop-up dialog that contains 2 options: allow and deny.](https://developer.android.com/static/images/training/permissions/install-time.svg) **Figure 2.** The list of an app's install-time permissions, which appears in an app store.

Install-time permissions give your app limited access to restricted data or
let your app perform restricted actions that minimally affect the
system or other apps. When you declare install-time permissions in your app, an
app store presents an install-time permission notice to the user when
they view an app's details page, as shown in figure 2. The
system automatically grants your app the permissions when the user installs your
app.

Android includes several sub-types of install-time permissions, including
normal permissions and signature permissions.

#### Normal permissions

These permissions allow access to data and actions that extend beyond your app's
sandbox but present very little risk to the user's
privacy and the operation of other apps.

The system assigns the `normal` protection level to normal permissions.

#### Signature permissions

The system grants a signature permission to an app only when the app is
signed by the same certificate as the app or the OS that defines the permission.

Applications that implement privileged services, such as autofill or VPN
services, also make use of signature permissions. These apps require
service-binding signature permissions so that only the system can bind
to the services.

> [!NOTE]
> **Note:** Some signature permissions aren't for use by third-party apps.

The system assigns the `signature` protection level to signature permissions.

### Runtime permissions

![A pop-up dialog that contains 2 options: allow and deny.](https://developer.android.com/static/images/training/permissions/runtime.svg) **Figure 3.** The system permission prompt that appears when your app requests a runtime permission.

Runtime permissions, also known as dangerous permissions, give your app
additional access to restricted data or let your app perform
restricted actions that more substantially affect the system and other apps.
Therefore, you need to [request runtime
permissions](https://developer.android.com/training/permissions/requesting) in your app before you can access
the restricted data or perform restricted actions. Don't assume
that these permissions have been previously granted---check them and,
if needed, request them before each access.

When your app requests a
runtime permission, the system presents a runtime permission prompt, as shown in
figure 3.

Many runtime permissions access *private user data*, a special type of
restricted data that includes potentially sensitive information. Examples of
private user data include location and contact information.

The microphone and camera provide access to particularly sensitive information.
Therefore, the system helps you [explain why your app accesses this
information](https://developer.android.com/training/permissions/explaining-access).

The system assigns the `dangerous` protection level to runtime permissions.

### Special permissions

Special permissions correspond to particular app operations. Only the platform
and OEMs can define special permissions. Additionally, the platform and OEMs
usually define special permissions when they want to protect access to
particularly powerful actions, such as drawing over other apps.

The **Special app access** page in system settings contains a set of
user-toggleable operations. Many of these operations are implemented as special
permissions.

Learn more about how to [request special
permissions](https://developer.android.com/training/permissions/requesting-special).

The system assigns the `appop` protection level to special permissions.

### Permission groups

Permissions can belong to [permission groups](https://developer.android.com/guide/topics/manifest/permission-group-element.html).
Permission groups consist of a set of logically related permissions. For
example, permissions to send and receive SMS messages might belong to the same
group, as they both relate to the application's interaction with SMS.

Permission groups help the system minimize the number of system dialogs that are
presented to the user when an app requests closely related permissions. When a
user is presented with a prompt to grant permissions for an application,
permissions belonging to the same group are presented in the same interface.
However, permissions can change groups without notice, so don't assume that a
particular permission is grouped with any other permission.

## Best practices

App permissions build on [system security
features](https://source.android.com/security/features) and help Android support
the following goals related to user privacy:

- **Control:** The user has control over the data that they share with apps.
- **Transparency:** The user understands what data an app uses and why the app accesses this data.
- **Data minimization:** An app accesses and uses only the data that's required for a specific task or action that the user invokes.

This section presents a set of core best practices for using permissions
effectively in your app. For more details on how you can work with permissions
on Android, visit the [app permissions best
practices](https://developer.android.com/training/permissions/usage-notes) page.

### Request a minimal number of permissions

When the user requests a particular action in your app, your app should request
only the permissions that it needs to complete that action. Depending on how you
are using the permissions, there might be an [alternative way to fulfill your
app's use case](https://developer.android.com/training/permissions/evaluating) without relying on access to
sensitive information.

### Associate runtime permissions with specific actions

Request permissions as late into the flow of your app's use cases as possible.
For example, if your app lets users send audio messages to others, wait
until the user has navigated to the messaging screen and has pressed the **Send
audio message** button. After the user presses the button, your app can then
request access to the microphone.

### Consider your app's dependencies

When you include a library, you also inherit its permission requirements. Be
aware of the permissions that each dependency requires and what those
permissions are used for.

### Be transparent

When you make a permissions request, be clear about what you're accessing,
why, and what functionalities are affected if permissions are denied,
so users can make informed decisions.

### Make system accesses explicit

When you access sensitive data or hardware, such as the camera or microphone,
provide a continuous indication in your app if the system doesn't already
[provide these indicators](https://developer.android.com/training/permissions/explaining-access#indicators).
This reminder helps users understand exactly when your app accesses restricted
data or performs restricted actions.

## Permissions in system components

Permissions aren't only for requesting system functionality. Your app's system
components can restrict which other apps can interact with your app, as
described on the page about how to [restrict interactions with other
apps](https://developer.android.com/training/permissions/restrict-interactions).

<a id="ref-references-android-privacy-and-security-risks-sender-of-pending-intents-md"></a>
### Reference: `references/android/privacy-and-security/risks/sender-of-pending-intents.md`

<br />

**OWASP category:** [MASVS-CODE: Code Quality](https://mas.owasp.org/MASVS/10-MASVS-CODE)

## Overview

Using [`PendingIntent.getCreator*()`](https://developer.android.com/reference/android/app/PendingIntent#public-methods_1) or [`PendingIntent.getTarget*()`](https://developer.android.com/reference/android/app/PendingIntent#public-methods_1) to determine whether to trust a PendingIntent's sender creates an
exploitation risk.

[`PendingIntent.getCreator*()`](https://developer.android.com/reference/android/app/PendingIntent#public-methods_1) or
[`PendingIntent.getTarget*()`](https://developer.android.com/reference/android/app/PendingIntent#public-methods_1) returns the PendingIntent's
creator, which does not always match its sender. The creator may be trusted, but
the sender should **never** be trusted, as the sender might be a malicious app
that acquired another app's PendingIntent using a variety of mechanisms, for
example:

- from [`NotificationListenerService`](https://developer.android.com/reference/android/service/notification/NotificationListenerService)
- legitimate use cases that are part of the vulnerable app.

An example of a legitimate use of [`PendingIntent.getCreator*()`](https://developer.android.com/reference/android/app/PendingIntent#public-methods_1) or [`PendingIntent.getTarget*()`](https://developer.android.com/reference/android/app/PendingIntent#public-methods_1) would be to show
the icon of the app that will be started by the PendingIntent.

## Impact

Trusting a PendingIntent's sender because you queried (and trust) the creator
can lead to vulnerabilities. If an app trusts the PendingIntent's sender based
on its creator, and then shares its authentication or authorization logic, then
whenever the PendingIntent's sender is a malicious app, this would lead to an
authentication bypass or potentially even remote code execution based on
invalidated, untrusted input, depending on the implementation of the vulnerable
application's code.

## Mitigations

### Distinguish between sender and creator

Any type of authentication or authorization logic performed when receiving a
PendingIntent must not be based on assumptions regarding the PendingIntent's
creator identified using either [`PendingIntent.getCreator*()`](https://developer.android.com/reference/android/app/PendingIntent#public-methods_1)
or [`PendingIntent.getTarget*()`](https://developer.android.com/reference/android/app/PendingIntent#public-methods_1).

### Use alternative ways to validate callers

If you need to authenticate the caller, instead of using PendingIntent, you
should use a Service or ContentProvider -- both allow fetching the caller UID
with [Binder.getCallingUid()](https://developer.android.com/reference/android/os/Binder#getCallingUid()) when you are in the context of dispatching an
incoming IPC. The UID can be queried later by using
[PackageManager.getPackagesForUid()](https://developer.android.com/reference/android/content/pm/PackageManager#getPackagesForUid(int)).

Another approach, available from API level 34, would be to use
[BroadcastReceiver.getSentFromUid()](https://developer.android.com/reference/android/content/BroadcastReceiver#getSentFromUid()) or
[BroadcastReceiver.getSentFromPackage()](https://developer.android.com/reference/android/content/BroadcastReceiver#getSentFromPackage()) if the sender opted in to sharing
identity during broadcast using [BroadcastOptions.isShareIdentityEnabled()](https://developer.android.com/reference/android/app/BroadcastOptions#isShareIdentityEnabled()).

You should always check if the calling package has the expected signature, as
sideloaded packages can have package names overlapping with ones from the Play
Store.

## Resources

- [Pending Intent](https://developer.android.com/reference/android/app/PendingIntent)

<a id="ref-references-android-training-data-storage-shared-photo-picker-index-md"></a>
### Reference: `references/android/training/data-storage/shared/photo-picker/index.md`

![Picker dialog appears with media files on your device so you can select an item to share with the app.](https://developer.android.com/static/images/training/data-storage/kotlin-picker.gif) **Figure 1.** The photo picker provides an intuitive UI for sharing photos with your app.

The photo picker provides a browsable interface that presents the
user with their media library, sorted by date from newest to oldest. The
photo picker provides a safe, built-in way for users to grant your app access to
only selected images and videos, instead of their entire media library.

Users who have eligible cloud media providers on their device are also able to
select from photos and videos stored remotely. [Learn more about cloud media
providers](https://developer.android.com/guide/topics/providers/cloud-media-provider).

The tool updates automatically, offering expanded functionality to your app's
users over time without requiring any code changes.

## Use Jetpack Activity contracts

To simplify photo picker integration, include version 1.7.0 or higher of the
[`androidx.activity`](https://developer.android.com/jetpack/androidx/releases/activity#1.7.0) library.

Use the following activity result contracts to launch the photo picker:

- [`PickVisualMedia`](https://developer.android.com/reference/kotlin/androidx/activity/result/contract/ActivityResultContracts.PickVisualMedia) to [select a single image or video](https://developer.android.com/training/data-storage/shared/photo-picker#select-single-item).
- [`PickMultipleVisualMedia`](https://developer.android.com/reference/kotlin/androidx/activity/result/contract/ActivityResultContracts.PickMultipleVisualMedia) to [select multiple images or videos](https://developer.android.com/training/data-storage/shared/photo-picker#select-multiple-items).

If the photo picker isn't available on a device, the library
automatically invokes the
[`ACTION_OPEN_DOCUMENT`](https://developer.android.com/reference/kotlin/android/content/Intent#action_open_document)
intent action instead. This intent is supported on devices that run Android 4.4
(API level 19) or higher. You can verify whether the photo picker is available
on a given device by calling
[`isPhotoPickerAvailable()`](https://developer.android.com/reference/kotlin/androidx/activity/result/contract/ActivityResultContracts.PickVisualMedia#isPhotoPickerAvailable(android.content.Context)).

### Select a single media item

To select a single media item, use the `PickVisualMedia` activity result
contract, as shown in the following code snippet:

### Views

```kotlin
// Registers a photo picker activity launcher in single-select mode.
val pickMedia = registerForActivityResult(PickVisualMedia()) { uri ->
    // Callback is invoked after the user selects a media item or closes the
    // photo picker.
    if (uri != null) {
        Log.d("PhotoPicker", "Selected URI: $uri")
    } else {
        Log.d("PhotoPicker", "No media selected")
    }
}

// Include only one of the following calls to launch(), depending on the types
// of media that you want to let the user choose from.

// Launch the photo picker and let the user choose images and videos.
pickMedia.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo))

// Launch the photo picker and let the user choose only images.
pickMedia.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))

// Launch the photo picker and let the user choose only videos.
pickMedia.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly))

// Launch the photo picker and let the user choose only images/videos of a
// specific MIME type, such as GIFs.
val mimeType = "image/gif"
pickMedia.launch(PickVisualMediaRequest(PickVisualMedia.SingleMimeType(mimeType)))
```

### Views

```java
// Registers a photo picker activity launcher in single-select mode.
ActivityResultLauncher<PickVisualMediaRequest> pickMedia =
        registerForActivityResult(new PickVisualMedia(), uri -> {
    // Callback is invoked after the user selects a media item or closes the
    // photo picker.
    if (uri != null) {
        Log.d("PhotoPicker", "Selected URI: " + uri);
    } else {
        Log.d("PhotoPicker", "No media selected");
    }
});

// Include only one of the following calls to launch(), depending on the types
// of media that you want to let the user choose from.

// Launch the photo picker and let the user choose images and videos.
pickMedia.launch(new PickVisualMediaRequest.Builder()
        .setMediaType(PickVisualMedia.ImageAndVideo.INSTANCE)
        .build());

// Launch the photo picker and let the user choose only images.
pickMedia.launch(new PickVisualMediaRequest.Builder()
        .setMediaType(PickVisualMedia.ImageOnly.INSTANCE)
        .build());

// Launch the photo picker and let the user choose only videos.
pickMedia.launch(new PickVisualMediaRequest.Builder()
        .setMediaType(PickVisualMedia.VideoOnly.INSTANCE)
        .build());

// Launch the photo picker and let the user choose only images/videos of a
// specific MIME type, such as GIFs.
String mimeType = "image/gif";
pickMedia.launch(new PickVisualMediaRequest.Builder()
        .setMediaType(new PickVisualMedia.SingleMimeType(mimeType))
        .build());
```

### Compose

```kotlin
// Registers a photo picker activity launcher in single-select mode.
val pickMedia = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
    // Callback is invoked after the user selects a media item or closes the
    // photo picker.
    if (uri != null) {
        Log.d("PhotoPicker", "Selected URI: $uri")
    } else {
        Log.d("PhotoPicker", "No media selected")
    }
}

// Include only one of the following calls to launch(), depending on the types
// of media that you want to let the user choose from.

// Launch the photo picker and let the user choose images and videos.
pickMedia.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo))

// Launch the photo picker and let the user choose only images.
pickMedia.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))

// Launch the photo picker and let the user choose only videos.
pickMedia.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly))

// Launch the photo picker and let the user choose only images/videos of a
// specific MIME type, such as GIFs.
val mimeType = "image/gif"
pickMedia.launch(PickVisualMediaRequest(PickVisualMedia.SingleMimeType(mimeType)))
```

> [!NOTE]
> **Note:** When using `PickVisualMedia`, the photo picker opens in half-screen mode.

### Select multiple media items

To select multiple media items, set a maximum number of selectable media files,
as shown in the following code snippet.

### Views

```kotlin
// Registers a photo picker activity launcher in multi-select mode.
// In this example, the app lets the user select up to 5 media files.
val pickMultipleMedia =
        registerForActivityResult(PickMultipleVisualMedia(5)) { uris ->
    // Callback is invoked after the user selects media items or closes the
    // photo picker.
    if (uris.isNotEmpty()) {
        Log.d("PhotoPicker", "Number of items selected: ${uris.size}")
    } else {
        Log.d("PhotoPicker", "No media selected")
    }
}

// For this example, launch the photo picker and let the user choose images
// and videos. If you want the user to select a specific type of media file,
// use the overloaded versions of launch(), as shown in the section about how
// to select a single media item.
pickMultipleMedia.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo))
```

### Views

```java
// Registers a photo picker activity launcher in multi-select mode.
// In this example, the app lets the user select up to 5 media files.
ActivityResultLauncher<PickVisualMediaRequest> pickMultipleMedia =
        registerForActivityResult(new PickMultipleVisualMedia(5), uris -> {
    // Callback is invoked after the user selects media items or closes the
    // photo picker.
    if (!uris.isEmpty()) {
        Log.d("PhotoPicker", "Number of items selected: " + uris.size());
    } else {
        Log.d("PhotoPicker", "No media selected");
    }
});

// For this example, launch the photo picker and let the user choose images
// and videos. If you want the user to select a specific type of media file,
// use the overloaded versions of launch(), as shown in the section about how
// to select a single media item.
pickMultipleMedia.launch(new PickVisualMediaRequest.Builder()
        .setMediaType(PickVisualMedia.ImageAndVideo.INSTANCE)
        .build());
```

### Compose

```kotlin
// Registers a photo picker activity launcher in multi-select mode.
// In this example, the app lets the user select up to 5 media files.
val pickMultipleMedia =
        rememberLauncherForActivityResult(PickMultipleVisualMedia(5)) { uris ->
    // Callback is invoked after the user selects media items or closes the
    // photo picker.
    if (uris.isNotEmpty()) {
        Log.d("PhotoPicker", "Number of items selected: ${uris.size}")
    } else {
        Log.d("PhotoPicker", "No media selected")
    }
}

// For this example, launch the photo picker and let the user choose images
// and videos. If you want the user to select a specific type of media file,
// use the overloaded versions of launch(), as shown in the section about how
// to select a single media item.
pickMultipleMedia.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo))
```

The platform limits the maximum number of files that you can ask the user to
select in the photo picker. To access this limit, call
[`getPickImagesMaxLimit()`](https://developer.android.com/reference/android/provider/MediaStore#getPickImagesMaxLimit()).
On devices where the photo picker isn't supported, this limit is ignored.

> [!NOTE]
> **Note:** If the photo picker isn't available and the support library invokes the `ACTION_OPEN_DOCUMENT` intent action, the system ignores the specified maximum number of selectable media files.

## Device availability

The photo picker is available on devices that meet the following criteria:

- Run Android 11 (API level 30) or higher
- Receive changes to [Modular System Components](https://source.android.com/devices/architecture/modular-system) through [Google System Updates](https://support.google.com/product-documentation/answer/11412553)

Older devices that run Android 4.4 (API level 19) through Android 10 (API level
29) and Android Go devices running Android 11 or 12 that support Google Play
services can install a backported version of the photo picker. To enable the
automatic installation of the backported photo picker module through Google Play
services, add the following entry to the `<application>` tag in your app's
manifest file:

```xml
<!-- Trigger Google Play services to install the backported photo picker module. -->
<service android:name="com.google.android.gms.metadata.ModuleDependencies"
         android:enabled="false"
         android:exported="false"
         tools:ignore="MissingClass">
    <intent-filter>
        <action android:name="com.google.android.gms.metadata.MODULE_DEPENDENCIES" />
    </intent-filter>
    <meta-data android:name="photopicker_activity:0:required" android:value="" />
</service>
```

## Persist media file access

By default, the system grants your app access to media files until the device is
restarted or until your app stops. If your app performs long-running work, such
as uploading a large file in the background, you might need this access to be
persisted for a longer period of time. To do so, call the
[`takePersistableUriPermission()`](https://developer.android.com/reference/android/content/ContentResolver#takePersistableUriPermission(android.net.Uri,%20int))
method:

### Kotlin

```kotlin
val flag = Intent.FLAG_GRANT_READ_URI_PERMISSION
context.contentResolver.takePersistableUriPermission(uri, flag)
```

### Java

```java
int flag = Intent.FLAG_GRANT_READ_URI_PERMISSION;
context.contentResolver.takePersistableUriPermission(uri, flag);
```

> [!NOTE]
> **Note:** An app can only have up to 5,000 media grants at any one time. For every additional photo or video access granted after 5,000 have been selected, the system removes the first grant on the list to accommodate this request.

## Handle HDR video with transcoding

Android 13 (API 33) introduced the capability to capture **High Dynamic Range
(HDR) videos** . While HDR offers a richer visual experience, some older apps
might not be equipped to handle these newer formats, leading to issues like
unnatural color rendition during playback (such as green-tinted faces). To
address this compatibility gap, the photo picker offers a transcoding feature
that can automatically convert HDR videos to **Standard Dynamic Range (SDR)**
format before providing them to the requesting app.

The primary goal of photo picker transcoding is to ensure a consistent and
visually accurate media experience across a wider range of applications, even
those that don't yet have explicit HDR support. By transcoding HDR video to SDR,
photo picker aims to improve app compatibility and provide a seamless user
experience.

### How photo picker transcoding works

Photo picker HDR transcoding is not enabled by default. To enable this feature,
your app needs to explicitly declare its media format handling capabilities when
launching the photo picker.

Your app provides its media processing capabilities to the photo picker. This is
done when launching the photo picker using the AndroidX Activity library by
adding `mediaCapabilities` to the `PickVisualMediaRequest.Builder`. A new API,
`setMediaCapabilitiesForTranscoding(capabilities: MediaCapabilities?)`, has been
added to the `PickVisualMediaRequest.Builder` to facilitate this.

You can control HDR transcoding behavior using the `MediaCapabilities` class.
Provide a `MediaCapabilities` object specifying exactly which HDR types your app
supports (e.g., `TYPE_HLG10`, `TYPE_HDR10`, `TYPE_HDR10_PLUS`,
`TYPE_DOLBY_VISION`).

To disable transcoding entirely, pass `null` for
`MediaCapabilities`. Any HDR type *not* explicitly listed in your provided
capabilities will be considered unsupported. This API is supported on **Android
13 (API level 33) and higher** and is annotated with
`@RequiresApi(Build.VERSION_CODES.TIRAMISU)`.

```kotlin
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.annotation.RequiresApi
import android.os.Build
import android.util.Log
import android.provider.MediaStore

// Registers a photo picker activity launcher.
val pickMedia = registerForActivityResult(PickVisualMedia()) { uri ->
    // Callback invoked after media selected or picker activity closed.
    if (uri != null) {
        Log.d("photo picker", "Selected URI: $uri")
    } else {
        Log.d("photo picker", "No media selected")
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
fun launchPhotoPickerWithTranscodingSupport() {
    val mediaCapabilities = MediaCapabilities.Builder()
        .addSupportedHdrType(MediaCapabilities.HdrType.TYPE_HLG10)
        .build()

    // Launch the photo picker and let the user choose only videos with
    // transcoding enabled.
    pickMedia.launch(PickVisualMediaRequest.Builder()
        .setMediaType(PickVisualMedia.VideoOnly)
        .setMediaCapabilitiesForTranscoding(mediaCapabilities)
        .build())
}
```

The transcoding by photo picker is based on both the app's media capabilities
and the chosen video. A URI to the transcoded video is returned if transcoding
is performed.

### Important considerations for HDR transcoding

- **Performance and storage:** Transcoding takes processing time and creates a new file, which consumes storage space.
- **Video length limit:** To balance user experience and storage constraints, there is a 1 minute limit on video length.
- **Cached file management:** Cached transcoded files are periodically cleared during idle maintenance to prevent excessive storage usage.
- **Device availability:** Photo picker transcoding is supported on **Android 13
  (API level 33) and later**.
- **AndroidX activity integration:** Ensure you are using version 1.11.0-alpha01 or a later alpha/beta/RC/stable release of the AndroidX Activity library, as this includes the necessary `setMediaCapabilitiesForTranscoding` API.

<a id="ref-references-android-training-permissions-requesting-md"></a>
### Reference: `references/android/training/permissions/requesting.md`

[Video](https://www.youtube.com/watch?v=x38dYUm7tCY)

Every Android app runs in a limited-access sandbox. If your app needs to use
resources or information outside of its own sandbox, you can [declare a
runtime permission](https://developer.android.com/training/permissions/declaring) and set up a permission request that provides this
access. These steps are part of the [workflow for using permissions](https://developer.android.com/training/basics/permissions#workflow).

If you declare any [dangerous permissions](https://developer.android.com/guide/topics/permissions/overview#dangerous_permissions), and if your app is installed on
a device that runs Android 6.0 (API level 23) or higher, you must request the
dangerous permissions at runtime by following the steps in this guide.

If you don't declare any dangerous permissions, or if your app is installed on
a device that runs Android 5.1 (API level 22) or lower, the permissions are
automatically granted, and you don't need to complete any of the remaining
steps on this page.

> [!NOTE]
> **Note:** Some permissions guard access to system resources that are particularly sensitive or are not directly related to user privacy. There's a [different
> process for requesting these special permissions](https://developer.android.com/training/permissions/requesting-special).

## Basic principles

The basic principles for requesting permissions at runtime are as follows:

- Ask for a permission in context, when the user starts to interact with the feature that requires it.
- Don't block the user. Always provide the option to cancel an educational UI flow, such as a flow that explains the rationale for requesting permissions.
- If the user denies or revokes a permission that a feature needs, gracefully degrade your app so that the user can continue using your app, possibly by disabling the feature that requires the permission.
- Don't assume any system behavior. For example, don't assume that permissions appear in the same *permission group*. A permission group merely helps the system minimize the number of system dialogs that are presented to the user when an app requests closely related permissions.

## Workflow for requesting permissions

Before you declare and request runtime permissions in your app, [evaluate
whether your app needs to do so](https://developer.android.com/training/permissions/evaluating). You can fulfill many use cases in your
app, such as taking photos, pausing media playback, and displaying relevant
ads, without needing to declare any permissions.

If you conclude that your app needs to declare and request runtime permissions,
complete these steps:

1. [**Declare** the permissions](https://developer.android.com/training/permissions/declaring) your app might need to request in your app's manifest file.
2. **Design** your app's user experience (UX) so that specific actions in your app are associated with specific runtime permissions. Let users know which actions might require them to grant permission for your app to access private user data.
3. [**Wait** for the user](https://developer.android.com/training/permissions/requesting#principles) to invoke the task or action in your app that requires access to specific private user data. At that time, your app can request the runtime permission that is required for accessing that data.
4. [**Check** whether the user has already granted](https://developer.android.com/training/permissions/declaring)

   runtime permission your app requires. If so, your app can access the private
   user data. If not, continue to the next step.

   You must check whether you have a permission every time you perform an
   operation that requires that permission.
5. [**Check** whether your app should show a rationale](https://developer.android.com/training/permissions/requesting#explain) to the user,
   explaining why your app needs the user to grant a particular runtime
   permission. If the system determines that your app shouldn't show a
   rationale, continue to the next step directly, without showing a UI element.

   If the system determines that your app should show a rationale, however,
   present the rationale to the user in a UI element. In this rationale,
   clearly explain what data your app is trying to access and what benefits the
   app can provide to the user if they grant the runtime permission. After the
   user acknowledges the rationale, continue to the next step.
6. [**Request** the runtime permission](https://developer.android.com/training/permissions/requesting#request-permission) your app requires
   to access the private user data. The system displays a runtime permission
   prompt, such as the one shown on the [permissions overview page](https://developer.android.com/guide/topics/permissions/overview#fig-runtime).

7. **Check** the user's response---whether they chose to grant or deny the
   runtime permission.

8. If the user granted the permission to your app, you can **access** the
   private user data. If the user denied the permission instead, [gracefully
   degrade your app experience](https://developer.android.com/training/permissions/requesting#handle-denial) so that it provides
   functionality to the user without the information that's protected by that
   permission.

Figure 1 illustrates the workflow and set of decisions associated with this
process:
![A flowchart illustrating the decision process for requesting runtime permissions, starting with an app action, checking if permission is granted, checking if rationale is needed, requesting permission, and handling the user's response.](https://developer.android.com/static/images/training/permissions/workflow-runtime.svg) **Figure 1.** Diagram that shows the workflow for declaring and requesting runtime permissions on Android.

## Determine whether your app was already granted the permission

To check whether the user already granted your app a particular permission, pass
that permission into the [`ContextCompat.checkSelfPermission()`](https://developer.android.com/reference/androidx/core/content/ContextCompat#checkSelfPermission(android.content.Context,%20java.lang.String)) method.
This method returns either [`PERMISSION_GRANTED`](https://developer.android.com/reference/android/content/pm/PackageManager#PERMISSION_GRANTED) or
[`PERMISSION_DENIED`](https://developer.android.com/reference/android/content/pm/PackageManager#PERMISSION_DENIED), depending on whether your app has the permission.

## Explain why your app needs the permission

The permissions dialog shown by the system when you call
[`requestPermissions()`](https://developer.android.com/reference/androidx/core/app/ActivityCompat#requestPermissions(android.app.Activity,%20java.lang.String%5B%5D,%20int)) says what permission your app wants, but doesn't
say why. In some cases, the user might find that puzzling. It is a good idea to
explain to the user why your app wants the permissions before you call
`requestPermissions()`.

Research shows that users are much more comfortable with permissions requests if
they know why the app needs them, such as whether the permission is needed to
support a core feature of the app or for advertising. As a result, if you are
only using a fraction of the API calls that fall under a permission group,
explicitly list which of those permissions you are using and why. For example,
if you are only using coarse location, let the user know this in your app
description or in help articles about your app.

Under certain conditions, it is also helpful to let users know about sensitive
data access in real time. For example, if you are accessing the camera or
microphone, consider letting the user know by using a notification icon
somewhere in your app, or in the notification tray (if the application is
running in the background), so it doesn't seem like you are collecting data
surreptitiously.

> [!NOTE]
> **Note:** Starting in Android 12 (API level 31), [privacy indicators](https://developer.android.com/training/permissions/explaining-access#indicators) notify the user whenever applications access the microphone or camera.

If you need to request a permission for a feature to work, but the reason is
not clear to the user, find a way to explain why you need sensitive permissions.

If the `ContextCompat.checkSelfPermission()` method returns `PERMISSION_DENIED`,
call [`shouldShowRequestPermissionRationale()`](https://developer.android.com/reference/androidx/core/app/ActivityCompat#shouldShowRequestPermissionRationale(android.app.Activity,%20java.lang.String)). If this method returns
`true`, show an educational UI to the user. In this UI, describe why
the feature that the user wants to enable needs a particular permission.

Additionally, if your app requests a permission related to location, microphone,
or camera, consider [explaining why your app needs access](https://developer.android.com/training/permissions/explaining-access) to this
information.

## Request permissions

After the user views an educational UI, or the return value of
`shouldShowRequestPermissionRationale()` indicates that you don't need to show
an educational UI, request the permission. Users see a system permission
dialog, where they can choose whether to grant a particular permission to your
app.

To do this, use the [`RequestPermission`](https://developer.android.com/reference/androidx/activity/result/contract/ActivityResultContracts.RequestPermission) contract, included in an AndroidX
library, where you [allow the system to manage the permission request code](https://developer.android.com/training/permissions/requesting#allow-system-manage-request-code)
for you. Because using the `RequestPermission` contract simplifies your logic,
it is the recommended solution when possible. However, if needed you can also
[manage a request code yourself](https://developer.android.com/training/permissions/requesting#manage-request-code-yourself) as part of the permission request and
include this request code in your permission callback logic.

### Allow the system to manage the permission request code

To allow the system to manage the request code that is associated with a
permissions request, add dependencies on the following libraries in your
module's `build.gradle` file:

- [`androidx.activity`](https://developer.android.com/jetpack/androidx/releases/activity#declaring_dependencies), version 1.2.0 or later
- [`androidx.fragment`](https://developer.android.com/jetpack/androidx/releases/fragment#declaring_dependencies), version 1.3.0 or later

You can then use one of the following classes:

- To request a single permission, use [`RequestPermission`](https://developer.android.com/reference/androidx/activity/result/contract/ActivityResultContracts.RequestPermission).
- To request multiple permissions at the same time, use [`RequestMultiplePermissions`](https://developer.android.com/reference/androidx/activity/result/contract/ActivityResultContracts.RequestMultiplePermissions).

The following steps show how to use the `RequestPermission` contract. The
process is nearly the same for the `RequestMultiplePermissions` contract.

1. In your activity or fragment's initialization logic, pass in an
   implementation of [`ActivityResultCallback`](https://developer.android.com/reference/androidx/activity/result/ActivityResultCallback) into a call to
   [`registerForActivityResult()`](https://developer.android.com/reference/androidx/activity/result/ActivityResultCaller#registerForActivityResult(androidx.activity.result.contract.ActivityResultContract%3CI,%20O%3E,%20androidx.activity.result.ActivityResultCallback%3CO%3E)). The `ActivityResultCallback` defines
   how your app handles the user's response to the permission request.

   Keep a reference to the return value of `registerForActivityResult()`, which
   is of type [`ActivityResultLauncher`](https://developer.android.com/reference/androidx/activity/result/ActivityResultLauncher).
2. To display the system permissions dialog when necessary, call the
   [`launch()`](https://developer.android.com/reference/androidx/activity/result/ActivityResultLauncher#launch(I)) method on the instance of `ActivityResultLauncher` that
   you saved in the previous step.

   After `launch()` is called, the system permissions dialog appears. When the
   user makes a choice, the system asynchronously invokes your implementation
   of `ActivityResultCallback`, which you defined in the previous step.
   **Note:** Your app *cannot* customize the dialog that appears
   when you call `launch()`. To provide more information or
   context to the user, change your app's UI so that it's easier for users to
   understand why a feature in your app needs a particular permission. For
   example, you might change the text in the button that enables the
   feature.

   Also, the text in the system permission dialog references the
   [permission
   group](https://developer.android.com/guide/topics/permissions/overview#group) associated with the permission that you requested. This
   permission grouping is designed for system ease-of-use, and your app
   shouldn't rely on permissions being within or outside of a specific
   permission group.

The following code snippet shows how to handle the permissions response:

### Kotlin

```kotlin
when {
    ContextCompat.checkSelfPermission(
            CONTEXT,
            Manifest.permission.REQUESTED_PERMISSION
            ) == PackageManager.PERMISSION_GRANTED -> {
        // You can use the API that requires the permission.
        performAction(...)
    }
    ActivityCompat.shouldShowRequestPermissionRationale(
            this, Manifest.permission.REQUESTED_PERMISSION) -> {
        // In an educational UI, explain to the user why your app requires this
        // permission for a specific feature to behave as expected, and what
        // features are disabled if it's declined. In this UI, include a
        // "cancel" or "no thanks" button that lets the user continue
        // using your app without granting the permission.
        showInContextUI(...)
    }
    else -> {
        // You can directly ask for the permission.
        requestPermissions(CONTEXT,
                arrayOf(Manifest.permission.REQUESTED_PERMISSION),
                REQUEST_CODE)
    }
}
```

### Java

```java
if (ContextCompat.checkSelfPermission(
        CONTEXT, Manifest.permission.REQUESTED_PERMISSION) ==
        PackageManager.PERMISSION_GRANTED) {
    // You can use the API that requires the permission.
    performAction(...);
} else if (ActivityCompat.shouldShowRequestPermissionRationale(
        this, Manifest.permission.REQUESTED_PERMISSION)) {
    // In an educational UI, explain to the user why your app requires this
    // permission for a specific feature to behave as expected, and what
    // features are disabled if it's declined. In this UI, include a
    // "cancel" or "no thanks" button that lets the user continue
    // using your app without granting the permission.
    showInContextUI(...);
} else {
    // You can directly ask for the permission.
    requestPermissions(CONTEXT,
            new String[] { Manifest.permission.REQUESTED_PERMISSION },
            REQUEST_CODE);
}
```

And this code snippet demonstrates the recommended process to check for
a permission and to request a permission from the user when necessary:

### Kotlin

```kotlin
when {
    ContextCompat.checkSelfPermission(
            CONTEXT,
            Manifest.permission.REQUESTED_PERMISSION
            ) == PackageManager.PERMISSION_GRANTED -> {
        // You can use the API that requires the permission.
    }
    ActivityCompat.shouldShowRequestPermissionRationale(
            this, Manifest.permission.REQUESTED_PERMISSION) -> {
        // In an educational UI, explain to the user why your app requires this
        // permission for a specific feature to behave as expected, and what
        // features are disabled if it's declined. In this UI, include a
        // "cancel" or "no thanks" button that lets the user continue
        // using your app without granting the permission.
        showInContextUI(...)
    }
    else -> {
        // You can directly ask for the permission.
        // The registered ActivityResultCallback gets the result of this request.
        requestPermissionLauncher.launch(
                Manifest.permission.REQUESTED_PERMISSION)
    }
}
```

### Java

```java
if (ContextCompat.checkSelfPermission(
        CONTEXT, Manifest.permission.REQUESTED_PERMISSION) ==
        PackageManager.PERMISSION_GRANTED) {
    // You can use the API that requires the permission.
    performAction(...);
} else if (ActivityCompat.shouldShowRequestPermissionRationale(
        this, Manifest.permission.REQUESTED_PERMISSION)) {
    // In an educational UI, explain to the user why your app requires this
    // permission for a specific feature to behave as expected, and what
    // features are disabled if it's declined. In this UI, include a
    // "cancel" or "no thanks" button that lets the user continue
    // using your app without granting the permission.
    showInContextUI(...);
} else {
    // You can directly ask for the permission.
    // The registered ActivityResultCallback gets the result of this request.
    requestPermissionLauncher.launch(
            Manifest.permission.REQUESTED_PERMISSION);
}
```

### Manage the permission request code yourself

As an alternative to [allowing the system to manage the permission request
code](https://developer.android.com/training/permissions/requesting#allow-system-manage-request-code), you can manage the permission request code yourself. To do so,
include the request code in a call to [`requestPermissions()`](https://developer.android.com/reference/androidx/core/app/ActivityCompat#requestPermissions(android.app.Activity,%20java.lang.String%5B%5D,%20int)).

> [!NOTE]
> **Note:** Your app cannot customize the dialog that appears when you call `requestPermissions()`. The text in the system permission dialog references a [permission group](https://developer.android.com/guide/topics/permissions/overview#perm-groups), but this permission grouping is designed for system ease-of-use. Your app must not rely on permissions being within or outside of a specific permission group.

The following code snippet demonstrates how to request a permission using a
request code:

### Kotlin

```kotlin
when {
    ContextCompat.checkSelfPermission(
            CONTEXT,
            Manifest.permission.REQUESTED_PERMISSION
            ) == PackageManager.PERMISSION_GRANTED -> {
        // You can use the API that requires the permission.
        performAction(...)
    }
    ActivityCompat.shouldShowRequestPermissionRationale(
            this, Manifest.permission.REQUESTED_PERMISSION) -> {
        // In an educational UI, explain to the user why your app requires this
        // permission for a specific feature to behave as expected, and what
        // features are disabled if it's declined. In this UI, include a
        // "cancel" or "no thanks" button that lets the user continue
        // using your app without granting the permission.
        showInContextUI(...)
    }
    else -> {
        // You can directly ask for the permission.
        requestPermissions(CONTEXT,
                arrayOf(Manifest.permission.REQUESTED_PERMISSION),
                REQUEST_CODE)
    }
}
```

### Java

```java
if (ContextCompat.checkSelfPermission(
        CONTEXT, Manifest.permission.REQUESTED_PERMISSION) ==
        PackageManager.PERMISSION_GRANTED) {
    // You can use the API that requires the permission.
    performAction(...);
} else if (ActivityCompat.shouldShowRequestPermissionRationale(
        this, Manifest.permission.REQUESTED_PERMISSION)) {
    // In an educational UI, explain to the user why your app requires this
    // permission for a specific feature to behave as expected, and what
    // features are disabled if it's declined. In this UI, include a
    // "cancel" or "no thanks" button that lets the user continue
    // using your app without granting the permission.
    showInContextUI(...);
} else {
    // You can directly ask for the permission.
    requestPermissions(CONTEXT,
            new String[] { Manifest.permission.REQUESTED_PERMISSION },
            REQUEST_CODE);
}
```

After the user responds to the system permissions dialog, the system then
invokes your app's implementation of [`onRequestPermissionsResult()`](https://developer.android.com/reference/androidx/core/app/ActivityCompat.OnRequestPermissionsResultCallback#onRequestPermissionsResult(int,%20java.lang.String%5B%5D,%20int%5B%5D)). The
system passes in the user response to the permission dialog, as well as the
request code that you defined, as shown in the following code snippet:

### Kotlin

```kotlin
override fun onRequestPermissionsResult(requestCode: Int,
        permissions: Array<String>, grantResults: IntArray) {
    when (requestCode) {
        PERMISSION_REQUEST_CODE -> {
            // If request is cancelled, the result arrays are empty.
            if ((grantResults.isNotEmpty() &&
                    grantResults[0] == PackageManager.PERMISSION_GRANTED)) {
                // Permission is granted. Continue the action or workflow
                // in your app.
            } else {
                // Explain to the user that the feature is unavailable because
                // the feature requires a permission that the user has denied.
                // At the same time, respect the user's decision. Don't link to
                // system settings in an effort to convince the user to change
                // their decision.
            }
            return
        }

        // Add other 'when' lines to check for other
        // permissions this app might request.
        else -> {
            // Ignore all other requests.
        }
    }
}
```

### Java

```java
@Override
public void onRequestPermissionsResult(int requestCode, String[] permissions,
        int[] grantResults) {
    switch (requestCode) {
        case PERMISSION_REQUEST_CODE:
            // If request is cancelled, the result arrays are empty.
            if (grantResults.length > 0 &&
                    grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                // Permission is granted. Continue the action or workflow
                // in your app.
            }  else {
                // Explain to the user that the feature is unavailable because
                // the feature requires a permission that the user has denied.
                // At the same time, respect the user's decision. Don't link to
                // system settings in an effort to convince the user to change
                // their decision.
            }
            return;
        }
        // Other 'case' lines to check for other
        // permissions this app might request.
    }
}
```

### Request location permissions

When you request location permissions, follow the same best practices as
for any other [runtime permission](https://developer.android.com/training/permissions/requesting). One important difference when it comes
to location permissions is that the system includes multiple permissions related
to location. Which permissions you request, and how you request them, depend on
the location requirements for your app's use case.

#### Foreground location

If your app contains a feature that shares or receives location information
only once, or for a defined amount of time, then that feature requires
foreground location access. Some examples include the following:

- Within a navigation app, a feature lets users get turn-by-turn directions.
- Within a messaging app, a feature lets users share their current location with another user.

The system considers your app to be using foreground location if a feature of
your app accesses the device's current location in one of the following
situations:

- An activity that belongs to your app is visible.
- Your app is running a foreground service. When a foreground service is
  running, the system raises user awareness by showing a persistent
  notification. Your app retains access when it is placed in the background,
  such as when the user presses the **Home** button on their device or turns
  their device's display off.

  On Android 10 (API level 29) and higher, you must declare a [foreground
  service type](https://developer.android.com/guide/topics/manifest/service-element#foregroundservicetype) of `location`, as shown in the following code snippet. On
  earlier versions of Android, we recommend that you declare this foreground
  service type.

  ```xml
  <!-- Recommended for Android 9 (API level 28) and lower. -->
  <!-- Required for Android 10 (API level 29) and higher. -->
  <service
      android:name="MyNavigationService"
      android:foregroundServiceType="location" ... >
      <!-- Any inner elements go here. -->
  </service>
  ```

You declare a need for foreground location when your app requests either the
[`ACCESS_COARSE_LOCATION`](https://developer.android.com/reference/android/Manifest.permission#ACCESS_COARSE_LOCATION) permission or the
[`ACCESS_FINE_LOCATION`](https://developer.android.com/reference/android/Manifest.permission#ACCESS_FINE_LOCATION) permission, as shown in the following snippet:

```xml
<manifest ... >
  <!-- Include this permission any time your app needs location information. -->
  <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />

  <!-- Include only if your app benefits from precise location access. -->
  <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
</manifest>
```

#### Background location

An app requires background location access if a feature within the app
constantly shares location with other users or uses the [Geofencing API](https://developer.android.com/training/location/geofencing).
Several examples include the following:

- Within a family location sharing app, a feature lets users continuously share location with family members.
- Within an IoT app, a feature lets users configure their home devices such that they turn off when the user leaves their home and turn back on when the user returns home.

The system considers your app to be using background location if it accesses
the device's current location in any situation other than the ones described in
the [foreground location](https://developer.android.com/training/permissions/requesting#foreground-location) section. The background
location accuracy is the same as the [foreground location accuracy](https://developer.android.com/training/location/permissions#accuracy), which
depends on the location permissions that your app declares.

On Android 10 (API level 29) and higher, you must declare the
[`ACCESS_BACKGROUND_LOCATION`](https://developer.android.com/reference/android/Manifest.permission#ACCESS_BACKGROUND_LOCATION) permission in your app's manifest to request
background location access at runtime. On earlier versions of Android, when your
app receives foreground location access, it automatically receives background
location access as well.

```xml
<manifest ... >
  <!-- Required only when requesting background location access on
       Android 10 (API level 29) and higher. -->
  <uses-permission android:name="android.permission.ACCESS_BACKGROUND_LOCATION" />
</manifest>
```

> [!NOTE]
> **Note:** The Google Play Store has a [location policy](https://support.google.com/googleplay/android-developer/answer/9799150) concerning device location, restricting background location access to apps that need it for their core functionality and meet related policy requirements.

## Handle permission denial

If the user denies a permission request, your app must help them understand the implications of denying the permission. In particular, your app must make users aware of the features that don't work because of the missing permission. When you do so, keep the following best practices in mind:

- **Minimize functionality loss.** Users should be able to access the app to whatever extent is possible without the requested permissions. If functionality works at least to some extent with the data available, even if it is degraded compared to what would have been possible with the permission, keeping it on is the best option.
- **Guide the user's attention.** Highlight a specific part of your app's UI where there is limited functionality because your app doesn't have the necessary permission. Examples of what you can do include the following:

  - Show a message where the feature's results or data would have appeared.
  - Display a different button that contains an error icon and color.
- **Be specific.** Don't display a generic message. Instead, make clear which features are unavailable because your app doesn't have the necessary permission.

- **Don't block the user interface.** In other words, don't display a full-screen warning message that prevents users from continuing to use your app at all.

- **Accept the user's preference:** While it is okay to communicate to users how their functionality is being impacted by lack of access to the requested permissions, they should not feel pressured to change their mind. Letting a user know that they aren't getting full feature access when it is appropriate (such as when attempting to use a part of the app blocked without the permission) is important, but persistent nagging to reconsider is not respectful of their choice.

Following these guidelines can help ensure that users feel empowered to manage access to their private data in a way that aligns with their values. Failing to gracefully accept highly visible user privacy decisions damages the trust and reputation not only of your app, but of the ecosystem as a whole.

> [!TIP]
> **Tip:** We recommend that your app encourages the best user experience possible, even after permission denials. For example, if microphone access is denied, you must still promote full usability of text functionality.

Additionally, if the user taps Deny for a specific permission more than once during your app's lifetime of installation on a device, the user will no longer see the system permissions dialog if your app requests that permission again. The user's action implies "don't ask again," and is considered a permanent denial. It is very important to only prompt users for permissions when they need access to a specific feature; otherwise, you might inadvertently lose the ability to re-request permissions.
In certain situations, the permission might be denied automatically, without the user taking any action. (A permission might be granted automatically as well.) It is important to not assume anything about automatic behavior. Each time your app needs to access functionality that requires a permission, check that your app is still granted that permission.
To provide the best user experience when asking for app permissions, also see [App permissions best practices](https://developer.android.com/training/permissions/usage-notes).

### Inspect denial status when testing and debugging

To identify whether an app has been permanently denied permissions (for
debugging and testing purposes), use the following command:

```
adb shell dumpsys package PACKAGE_NAME
```

Where <var translate="no">PACKAGE_NAME</var> is the name of the package to inspect.

The output of the command contains sections that look like this:

```
...
runtime permissions:
  android.permission.POST_NOTIFICATIONS: granted=false, flags=[ USER_SENSITIVE_WHEN_GRANTED|USER_SENSITIVE_WHEN_DENIED]
  android.permission.ACCESS_FINE_LOCATION: granted=false, flags=[ USER_SET|USER_FIXED|USER_SENSITIVE_WHEN_GRANTED|USER_SENSITIVE_WHEN_DENIED]
  android.permission.BLUETOOTH_CONNECT: granted=false, flags=[ USER_SENSITIVE_WHEN_GRANTED|USER_SENSITIVE_WHEN_DENIED]
...
```

Permissions that have been denied once by the user are flagged by `USER_SET`.
Permissions that have been denied permanently by selecting **Deny** twice are
flagged by `USER_FIXED`.

To make sure that testers see the request dialog during testing, reset these
flags when you're done debugging your app. To do this, use the command:

```
adb shell pm clear-permission-flags PACKAGE_NAME PERMISSION_NAME user-set user-fixed
```

<var translate="no">PERMISSION_NAME</var> is the name of the permission you want to
reset.

`PERMISSION_NAME` is the name of the permission you want to reset.

To view a complete list of Android app permissions, visit the [permissions API
reference page](https://developer.android.com/reference/android/Manifest.permission#constants_1).

## One-time permissions

![The option called 'Only this time' is the second of three buttons in
the dialog.](https://developer.android.com/static/images/training/permissions/one-time-prompt.svg) **Figure 2.** System dialog that appears when an app requests a one-time permission.

Starting in Android 11 (API level 30), whenever your app requests a permission
related to location, microphone, or camera, the user-facing permissions dialog
contains an option called **Only this time** , as shown in figure 2. If the user
selects this option in the dialog, your app is granted a temporary *one-time
permission*.

Your app can then access the related data for a period of time that depends on
your app's behavior and the user's actions:

- While your app's activity is visible, your app can access the data.
- If the user sends your app to the background, your app can continue to access the data for a short period of time.
- If you launch a foreground service while the activity is visible, and the user then moves your app to the background, your app can continue to access the data until the foreground service stops.

### App process terminates when permission revoked

If the user revokes the one-time permission, such as in system settings, your
app cannot access the data, regardless of whether you launched a foreground
service. As with any permission, if the user revokes your app's one-time
permission, your app's process terminates.

When the user next opens your app and a feature in your app requests access to
location, microphone, or camera, the user is prompted for the permission again.

> [!NOTE]
> **Note:** If your app already follows [best practices](https://developer.android.com/training/permissions/usage-notes) when it requests runtime permissions, you don't need to add or change any logic in your app to support one-time permissions.

## Reset unused permissions

Android provides several ways to reset unused runtime permissions to their
default, denied state:

- An API where you can proactively [remove your app's access](https://developer.android.com/training/permissions/requesting#remove-app-access) to an unused runtime permission.
- A system mechanism that automatically [resets the permissions of unused
  apps](https://developer.android.com/training/permissions/requesting#auto-reset-permissions-unused-apps).

### Remove app access

On Android 13 (API level 33) and higher, you can remove your app's access to
runtime permissions that your app no longer requires. When you update your app,
perform this step so that users are more likely to understand why your app
continues to request specific permissions. This knowledge helps build user
trust in your app.

To remove access to a runtime permission, pass the name of that permission into
[`revokeSelfPermissionOnKill()`](https://developer.android.com/reference/android/content/Context#revokeSelfPermissionOnKill(java.lang.String)). To remove access to a group of runtime
permissions at the same time, pass a collection of permission names into
[`revokeSelfPermissionsOnKill()`](https://developer.android.com/reference/android/content/Context#revokeSelfPermissionsOnKill(java.util.Collection%3Cjava.lang.String%3E)). The permission removal process happens
asynchronously and kills all processes associated with your app's UID.

> [!NOTE]
> **Note:** For system settings to show that your app doesn't access data in a particular [permission group](https://developer.android.com/reference/android/Manifest.permission_group), you must remove access to **all** permissions in that permission group. In this case, it can be helpful to call `revokeSelfPermissionsOnKill()` and pass in multiple permissions within the permission group.

For the system to remove your app's access to the permissions, all processes
tied to your app must be killed. When you call the API, the system determines
when it is safe to kill these processes. Usually, the system waits until your
app spends an extended period of time running in the background instead of the
foreground.

To inform the user that your app no longer requires access to specific runtime
permissions, show a dialog the next time the user launches your app. This
dialog can include the list of permissions.

### Auto-reset permissions of unused apps

If your app targets Android 11 (API level 30) or higher and is not used for a
few months, the system protects user data by automatically resetting the
sensitive runtime permissions that the user had granted your app. Learn more in
the guide about [app hibernation](https://developer.android.com/topic/performance/app-hibernation).

## Request to become the default handler if necessary

Some apps depend on access to sensitive user information related to call logs
and SMS messages. If you want to request the permissions specific to call logs
and SMS messages and publish your app to the Play Store, you must prompt the
user to set your app as the *default handler* for a core system function before
requesting these runtime permissions.

For more information on default handlers, including guidance on showing a
default handler prompt to users, [see the guide about permissions used only in
default handlers](https://developer.android.com/guide/topics/permissions/default-handlers).

## Grant all runtime permissions for testing purposes

To grant all runtime permissions automatically when you install an app on an
emulator or test device, use the `-g` option for the `adb shell install`
command, as demonstrated in the following code snippet:

    adb shell install -g PATH_TO_APK_FILE

## Additional resources

For additional information about permissions, read these articles:

- [Permissions overview](https://developer.android.com/guide/topics/permissions/overview)
- [App permissions best practices](https://developer.android.com/training/permissions/usage-notes)

To learn more about requesting permissions, review the [permissions samples](https://github.com/android/platform-samples/tree/main/samples/privacy/permissions).
