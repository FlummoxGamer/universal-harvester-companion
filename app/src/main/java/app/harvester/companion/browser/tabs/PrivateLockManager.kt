package app.harvester.companion.browser.tabs

import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.harvester.companion.SettingsPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Biometric & Device Credential lock for Private Tabs across Android 8–16 (API 26–36).
 * Prefers Class 3 (BIOMETRIC_STRONG) backed by an Android Keystore AES-GCM CryptoObject,
 * with clean fallback to device PIN/pattern/password or weak biometrics when needed.
 */
object PrivateLockManager {
    private val _isLockedFlow = MutableStateFlow(false)
    val isLockedFlow: StateFlow<Boolean> = _isLockedFlow.asStateFlow()

    fun isLockEnabled(context: Context): Boolean {
        return SettingsPrefs.getBool(context, SettingsPrefs.K_TAB_PRIVATE_LOCK_ENABLED, false)
    }

    fun isDeviceAuthAvailable(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km?.isDeviceSecure == true) return true
        val bm = BiometricManager.from(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val res = bm.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
            return res == BiometricManager.BIOMETRIC_SUCCESS
        }
        return bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS ||
            bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }

    fun onAppBackgrounded(context: Context, hasPrivateTabs: Boolean) {
        if (hasPrivateTabs && isLockEnabled(context) && isDeviceAuthAvailable(context)) {
            _isLockedFlow.value = true
        }
    }

    fun onLockSettingChanged(enabled: Boolean) {
        if (!enabled) {
            _isLockedFlow.value = false
        }
    }

    fun onAllPrivateClosed() {
        _isLockedFlow.value = false
    }

    fun unlockNow() {
        _isLockedFlow.value = false
    }

    fun promptUnlock(
        context: Context,
        onUnlocked: () -> Unit = {},
        onError: (String) -> Unit = {},
    ) {
        if (!isDeviceAuthAvailable(context)) {
            _isLockedFlow.value = false
            onUnlocked()
            return
        }
        val activity = findFragmentActivity(context)
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            onError("Unable to open authentication prompt")
            return
        }

        val km = activity.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val hasDeviceCredential = km?.isDeviceSecure == true
        val bm = BiometricManager.from(activity)
        val strongAvailable =
            bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
                BiometricManager.BIOMETRIC_SUCCESS

        if (strongAvailable) {
            val cipher = PrivateLockCrypto.createAuthCipher()
            if (cipher != null) {
                launchCryptoBiometricPrompt(
                    activity = activity,
                    cipher = cipher,
                    hasDeviceCredential = hasDeviceCredential,
                    onUnlocked = onUnlocked,
                    onError = onError,
                )
                return
            }
        }

        launchFallbackAuthPrompt(
            activity = activity,
            hasDeviceCredential = hasDeviceCredential,
            onUnlocked = onUnlocked,
            onError = onError,
        )
    }

    private fun launchCryptoBiometricPrompt(
        activity: FragmentActivity,
        cipher: javax.crypto.Cipher,
        hasDeviceCredential: Boolean,
        onUnlocked: () -> Unit,
        onError: (String) -> Unit,
    ) {
        try {
            val executor = ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt(
                activity,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (PrivateLockCrypto.verifyAuthenticatedCipher(result.cryptoObject?.cipher)) {
                            _isLockedFlow.value = false
                            onUnlocked()
                        } else {
                            onError("Cryptographic verification failed")
                        }
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON && hasDeviceCredential) {
                            launchFallbackAuthPrompt(
                                activity = activity,
                                hasDeviceCredential = true,
                                preferCredentialOnly = true,
                                onUnlocked = onUnlocked,
                                onError = onError,
                            )
                            return
                        }
                        if (!isUserCancellation(errorCode)) {
                            onError(errString.toString().ifBlank { "Authentication failed" })
                        }
                    }
                },
            )

            val promptInfo = BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock Private Tabs")
                .setSubtitle("Verify your identity to view private sessions")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButtonText(if (hasDeviceCredential) "Use device PIN" else "Cancel")
                .build()

            prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
        } catch (e: Exception) {
            if (hasDeviceCredential) {
                launchFallbackAuthPrompt(
                    activity = activity,
                    hasDeviceCredential = true,
                    preferCredentialOnly = true,
                    onUnlocked = onUnlocked,
                    onError = onError,
                )
            } else {
                onError(e.message ?: "Unable to start authentication")
            }
        }
    }

    private fun launchFallbackAuthPrompt(
        activity: FragmentActivity,
        hasDeviceCredential: Boolean,
        preferCredentialOnly: Boolean = false,
        onUnlocked: () -> Unit,
        onError: (String) -> Unit,
    ) {
        try {
            val executor = ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt(
                activity,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        _isLockedFlow.value = false
                        onUnlocked()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (!isUserCancellation(errorCode)) {
                            onError(errString.toString().ifBlank { "Authentication failed" })
                        }
                    }
                },
            )

            val builder = BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock Private Tabs")
                .setSubtitle("Verify your identity to view private sessions")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val authenticators = when {
                    preferCredentialOnly && hasDeviceCredential ->
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    hasDeviceCredential ->
                        BiometricManager.Authenticators.BIOMETRIC_WEAK or
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL
                    else ->
                        BiometricManager.Authenticators.BIOMETRIC_WEAK
                }
                builder.setAllowedAuthenticators(authenticators)
                if (!hasDeviceCredential) {
                    builder.setNegativeButtonText("Cancel")
                }
            } else {
                if (hasDeviceCredential) {
                    // Android 8–10 (API 26–29): setDeviceCredentialAllowed avoids IllegalArgumentException
                    // from combining/using DEVICE_CREDENTIAL via setAllowedAuthenticators on API <= 29.
                    @Suppress("DEPRECATION")
                    builder.setDeviceCredentialAllowed(true)
                } else {
                    builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                    builder.setNegativeButtonText("Cancel")
                }
            }

            prompt.authenticate(builder.build())
        } catch (e: Exception) {
            onError(e.message ?: "Unable to start authentication")
        }
    }

    private fun isUserCancellation(errorCode: Int): Boolean {
        return errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
            errorCode == BiometricPrompt.ERROR_CANCELED ||
            errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON
    }

    private fun findFragmentActivity(context: Context): FragmentActivity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is FragmentActivity) return current
            current = current.baseContext
        }
        return null
    }
}
