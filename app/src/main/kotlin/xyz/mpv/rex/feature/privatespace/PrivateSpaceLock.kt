package xyz.mpv.rex.feature.privatespace

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Result of checking a PIN attempt. */
sealed interface PinVerifyResult {
  data object Correct : PinVerifyResult
  data class Wrong(val remainingAttempts: Int) : PinVerifyResult
  data class LockedOut(val remainingMs: Long) : PinVerifyResult
}

/** How Private Space can be unlocked. */
enum class UnlockMethod {
  /** PIN only. */
  PIN,
  /** Fingerprint / face only; falls back to the PIN screen when biometrics are unavailable. */
  BIOMETRIC,
  /** PIN and fingerprint / face. */
  PIN_AND_BIOMETRIC,
}

/**
 * PIN gate for Private Space.
 *
 * The PIN is never stored: only a random salt and a PBKDF2-HMAC-SHA256 hash kept in the app's
 * private SharedPreferences. The same scheme protects the optional security-question answer, which
 * is normalised (trimmed, lower-cased) before hashing. This protects against a casual look at the
 * device; the files themselves are not encrypted and could be read with root access.
 */
class PrivateSpaceLock(context: Context) {
  private val prefs =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun isPinSet(): Boolean = prefs.getString(KEY_HASH, null) != null

  /** Remaining lockout in ms after too many wrong attempts, or 0 when not locked out. */
  fun lockoutRemainingMs(): Long {
    val remaining = prefs.getLong(KEY_LOCK_UNTIL, 0L) - System.currentTimeMillis()
    return remaining.coerceAtLeast(0L)
  }

  fun remainingAttempts(): Int {
    val failed = prefs.getInt(KEY_FAILED, 0)
    return (MAX_ATTEMPTS - failed).coerceIn(0, MAX_ATTEMPTS)
  }

  /** Hashes and stores a new PIN. Clears any previous lockout. */
  suspend fun setPin(pin: String): Unit =
    withContext(Dispatchers.Default) {
      val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
      val hash = derive(pin, salt, ITERATIONS)
      prefs
        .edit()
        .putString(KEY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
        .putString(KEY_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
        .putInt(KEY_ITERATIONS, ITERATIONS)
        .remove(KEY_FAILED)
        .remove(KEY_LOCK_UNTIL)
        .apply()
    }

  /** Checks [pin], updating the lockout counter. Expensive work runs off the main thread. */
  suspend fun verifyPin(pin: String): PinVerifyResult =
    withContext(Dispatchers.Default) {
      val now = System.currentTimeMillis()
      val lockUntil = prefs.getLong(KEY_LOCK_UNTIL, 0L)
      if (lockUntil > now) {
        return@withContext PinVerifyResult.LockedOut(lockUntil - now)
      }

      val storedHash = prefs.getString(KEY_HASH, null) ?: return@withContext PinVerifyResult.Wrong(0)
      val salt = runCatching { Base64.decode(prefs.getString(KEY_SALT, "") ?: "", Base64.NO_WRAP) }
        .getOrDefault(ByteArray(0))
      val iterations = prefs.getInt(KEY_ITERATIONS, ITERATIONS)
      val actual = derive(pin, salt, iterations)
      val expected = runCatching { Base64.decode(storedHash, Base64.NO_WRAP) }
        .getOrDefault(ByteArray(0))

      if (actual.isNotEmpty() && MessageDigest.isEqual(actual, expected)) {
        prefs.edit().remove(KEY_FAILED).remove(KEY_LOCK_UNTIL).apply()
        PinVerifyResult.Correct
      } else {
        val failed = prefs.getInt(KEY_FAILED, 0) + 1
        if (failed >= MAX_ATTEMPTS) {
          val until = now + LOCKOUT_MS
          prefs.edit().putLong(KEY_LOCK_UNTIL, until).remove(KEY_FAILED).apply()
          PinVerifyResult.LockedOut(LOCKOUT_MS)
        } else {
          prefs.edit().putInt(KEY_FAILED, failed).apply()
          PinVerifyResult.Wrong(MAX_ATTEMPTS - failed)
        }
      }
    }

  /** Removes the PIN, security question and unlock preference. The caller is responsible for wiping the vault if desired. */
  fun reset() {
    prefs.edit().clear().apply()
  }

  // ---------------------------------------------------------------------------------------------
  // Unlock method
  // ---------------------------------------------------------------------------------------------

  fun unlockMethod(): UnlockMethod {
    val stored = prefs.getString(KEY_UNLOCK_METHOD, null)
    return UnlockMethod.entries.firstOrNull { it.name == stored } ?: UnlockMethod.PIN_AND_BIOMETRIC
  }

  fun setUnlockMethod(method: UnlockMethod) {
    prefs.edit().putString(KEY_UNLOCK_METHOD, method.name).apply()
  }

  // ---------------------------------------------------------------------------------------------
  // Security question (recovery)
  // ---------------------------------------------------------------------------------------------

  fun hasRecovery(): Boolean =
    !prefs.getString(KEY_RECOVERY_HASH, null).isNullOrEmpty() &&
      !prefs.getString(KEY_RECOVERY_QUESTION, null).isNullOrBlank()

  fun recoveryQuestion(): String? =
    prefs.getString(KEY_RECOVERY_QUESTION, null)?.takeIf { hasRecovery() && it.isNotBlank() }

  /** Hashes and stores a new security question and answer, clearing any previous recovery lockout. */
  suspend fun setRecovery(question: String, answer: String): Unit =
    withContext(Dispatchers.Default) {
      val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
      val hash = derive(normalizeAnswer(answer), salt, ITERATIONS)
      prefs
        .edit()
        .putString(KEY_RECOVERY_QUESTION, question.trim())
        .putString(KEY_RECOVERY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
        .putString(KEY_RECOVERY_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
        .putInt(KEY_RECOVERY_ITERATIONS, ITERATIONS)
        .remove(KEY_RECOVERY_FAILED)
        .remove(KEY_RECOVERY_LOCK_UNTIL)
        .apply()
    }

  /** Remaining recovery lockout in ms after too many wrong answers, or 0 when not locked out. */
  fun recoveryLockoutRemainingMs(): Long {
    val remaining = prefs.getLong(KEY_RECOVERY_LOCK_UNTIL, 0L) - System.currentTimeMillis()
    return remaining.coerceAtLeast(0L)
  }

  /** Checks a security-question answer, with its own lockout counter independent of the PIN. */
  suspend fun verifyRecovery(answer: String): PinVerifyResult =
    withContext(Dispatchers.Default) {
      val now = System.currentTimeMillis()
      val lockUntil = prefs.getLong(KEY_RECOVERY_LOCK_UNTIL, 0L)
      if (lockUntil > now) {
        return@withContext PinVerifyResult.LockedOut(lockUntil - now)
      }

      val storedHash = prefs.getString(KEY_RECOVERY_HASH, null)
      if (storedHash.isNullOrEmpty()) return@withContext PinVerifyResult.Wrong(0)
      val salt =
        runCatching { Base64.decode(prefs.getString(KEY_RECOVERY_SALT, "") ?: "", Base64.NO_WRAP) }
          .getOrDefault(ByteArray(0))
      val iterations = prefs.getInt(KEY_RECOVERY_ITERATIONS, ITERATIONS)
      val actual = derive(normalizeAnswer(answer), salt, iterations)
      val expected =
        runCatching { Base64.decode(storedHash, Base64.NO_WRAP) }.getOrDefault(ByteArray(0))

      if (actual.isNotEmpty() && MessageDigest.isEqual(actual, expected)) {
        prefs.edit().remove(KEY_RECOVERY_FAILED).remove(KEY_RECOVERY_LOCK_UNTIL).apply()
        PinVerifyResult.Correct
      } else {
        val failed = prefs.getInt(KEY_RECOVERY_FAILED, 0) + 1
        if (failed >= MAX_ATTEMPTS) {
          val until = now + LOCKOUT_MS
          prefs
            .edit()
            .putLong(KEY_RECOVERY_LOCK_UNTIL, until)
            .remove(KEY_RECOVERY_FAILED)
            .apply()
          PinVerifyResult.LockedOut(LOCKOUT_MS)
        } else {
          prefs.edit().putInt(KEY_RECOVERY_FAILED, failed).apply()
          PinVerifyResult.Wrong(MAX_ATTEMPTS - failed)
        }
      }
    }

  private fun normalizeAnswer(answer: String): String = answer.trim().lowercase(Locale.ROOT)

  private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
    if (salt.isEmpty()) return ByteArray(0)
    val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
    return try {
      SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    } catch (_: Exception) {
      ByteArray(0)
    } finally {
      spec.clearPassword()
    }
  }

  companion object {
    const val PIN_LENGTH = 4
    const val MAX_ATTEMPTS = 5
    const val LOCKOUT_MS = 30_000L

    private const val PREFS_NAME = "private_space_lock"
    private const val KEY_SALT = "pin_salt"
    private const val KEY_HASH = "pin_hash"
    private const val KEY_ITERATIONS = "pin_iterations"
    private const val KEY_FAILED = "failed_attempts"
    private const val KEY_LOCK_UNTIL = "lock_until"
    private const val KEY_UNLOCK_METHOD = "unlock_method"
    private const val KEY_RECOVERY_QUESTION = "recovery_question"
    private const val KEY_RECOVERY_SALT = "recovery_salt"
    private const val KEY_RECOVERY_HASH = "recovery_hash"
    private const val KEY_RECOVERY_ITERATIONS = "recovery_iterations"
    private const val KEY_RECOVERY_FAILED = "recovery_failed_attempts"
    private const val KEY_RECOVERY_LOCK_UNTIL = "recovery_lock_until"
    private const val SALT_BYTES = 16
    private const val ITERATIONS = 100_000
    private const val KEY_BITS = 256
  }
}
