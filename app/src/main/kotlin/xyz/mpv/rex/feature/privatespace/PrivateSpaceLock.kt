package xyz.mpv.rex.feature.privatespace

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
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
 * private SharedPreferences. The same scheme protects the optional security-question answers, which
 * are normalised (trimmed, lower-cased) before hashing. This protects against a casual look at the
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
  // Security questions (recovery)
  // ---------------------------------------------------------------------------------------------

  /**
   * A stored security question: the question text plus the salted hash of its normalised answer.
   * The answer itself is never stored.
   */
  internal data class RecoveryEntry(
    val question: String,
    val salt: String,
    val hash: String,
    val iterations: Int,
  )

  /**
   * Input for [setRecovery]. When [answer] is blank and [existing] is given with the same question
   * text, the existing hash is kept (used when editing questions without retyping every answer).
   */
  internal data class RecoveryInput(
    val question: String,
    val answer: String,
    val existing: RecoveryEntry? = null,
  )

  fun hasRecovery(): Boolean = recoveryEntries().isNotEmpty()

  fun recoveryQuestions(): List<String> = recoveryEntries().map { it.question }

  /** All stored security questions. Falls back to the legacy single-question keys when present. */
  internal fun recoveryEntries(): List<RecoveryEntry> {
    val raw = prefs.getString(KEY_RECOVERY_ENTRIES, null)
    if (!raw.isNullOrBlank()) {
      val parsed =
        runCatching {
            val array = JSONArray(raw)
            buildList {
              for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val question = obj.optString("q")
                val salt = obj.optString("salt")
                val hash = obj.optString("hash")
                if (question.isNotBlank() && salt.isNotEmpty() && hash.isNotEmpty()) {
                  add(RecoveryEntry(question, salt, hash, obj.optInt("it", ITERATIONS)))
                }
              }
            }
          }
          .getOrDefault(emptyList())
      if (parsed.isNotEmpty()) return parsed
    }
    val question = prefs.getString(KEY_RECOVERY_QUESTION, null)
    val salt = prefs.getString(KEY_RECOVERY_SALT, null)
    val hash = prefs.getString(KEY_RECOVERY_HASH, null)
    if (!question.isNullOrBlank() && !salt.isNullOrEmpty() && !hash.isNullOrEmpty()) {
      return listOf(
        RecoveryEntry(question, salt, hash, prefs.getInt(KEY_RECOVERY_ITERATIONS, ITERATIONS))
      )
    }
    return emptyList()
  }

  /** Replaces the stored security questions, clearing any previous recovery lockout. */
  internal suspend fun setRecovery(inputs: List<RecoveryInput>): Unit =
    withContext(Dispatchers.Default) {
      val array = JSONArray()
      inputs.forEach { input ->
        val question = input.question.trim()
        val existing = input.existing
        val entry =
          if (input.answer.isBlank() && existing != null && existing.question == question) {
            existing
          } else {
            val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
            val hash = derive(normalizeAnswer(input.answer), salt, ITERATIONS)
            RecoveryEntry(
              question = question,
              salt = Base64.encodeToString(salt, Base64.NO_WRAP),
              hash = Base64.encodeToString(hash, Base64.NO_WRAP),
              iterations = ITERATIONS,
            )
          }
        array.put(
          JSONObject()
            .put("q", entry.question)
            .put("salt", entry.salt)
            .put("hash", entry.hash)
            .put("it", entry.iterations)
        )
      }
      prefs
        .edit()
        .putString(KEY_RECOVERY_ENTRIES, array.toString())
        .remove(KEY_RECOVERY_QUESTION)
        .remove(KEY_RECOVERY_SALT)
        .remove(KEY_RECOVERY_HASH)
        .remove(KEY_RECOVERY_ITERATIONS)
        .remove(KEY_RECOVERY_FAILED)
        .remove(KEY_RECOVERY_LOCK_UNTIL)
        .apply()
    }

  /** Remaining recovery lockout in ms after too many wrong answers, or 0 when not locked out. */
  fun recoveryLockoutRemainingMs(): Long {
    val remaining = prefs.getLong(KEY_RECOVERY_LOCK_UNTIL, 0L) - System.currentTimeMillis()
    return remaining.coerceAtLeast(0L)
  }

  /**
   * Checks the answers to all stored security questions in a single attempt, with its own lockout
   * counter independent of the PIN. Every question must be answered correctly.
   */
  suspend fun verifyRecovery(answers: List<String>): PinVerifyResult =
    withContext(Dispatchers.Default) {
      val now = System.currentTimeMillis()
      val lockUntil = prefs.getLong(KEY_RECOVERY_LOCK_UNTIL, 0L)
      if (lockUntil > now) {
        return@withContext PinVerifyResult.LockedOut(lockUntil - now)
      }

      val entries = recoveryEntries()
      if (entries.isEmpty()) return@withContext PinVerifyResult.Wrong(0)

      // Evaluate every answer (no short-circuit) so a failure can't be pinned to one question.
      val checks =
        entries.mapIndexed { index, entry ->
          val answer = answers.getOrNull(index).orEmpty()
          val salt =
            runCatching { Base64.decode(entry.salt, Base64.NO_WRAP) }.getOrDefault(ByteArray(0))
          val expected =
            runCatching { Base64.decode(entry.hash, Base64.NO_WRAP) }.getOrDefault(ByteArray(0))
          val actual = derive(normalizeAnswer(answer), salt, entry.iterations)
          actual.isNotEmpty() && MessageDigest.isEqual(actual, expected)
        }
      val allCorrect = entries.size == answers.size && checks.all { it }

      if (allCorrect) {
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
    const val MAX_RECOVERY_QUESTIONS = 5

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
    private const val KEY_RECOVERY_ENTRIES = "recovery_entries"
    private const val SALT_BYTES = 16
    private const val ITERATIONS = 100_000
    private const val KEY_BITS = 256
  }
}
