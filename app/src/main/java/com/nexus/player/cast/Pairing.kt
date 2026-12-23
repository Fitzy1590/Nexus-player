package com.nexus.player.cast

import java.security.MessageDigest
import java.security.SecureRandom

/** Persists the one paired token. */
interface PairStore { var token: String? }

/**
 * TV-side auth. A phone connects with either the stored token or the current PIN (shown on the TV).
 * A valid PIN yields the token, which the phone saves in `CastDeviceEntity.pairToken`.
 * After [MAX_PIN_FAILS] wrong PINs, PIN auth stays locked until [rotatePin].
 */
class Pairing(
    private val store: PairStore,
    private val rng: SecureRandom = SecureRandom(),
    /** Called with each new PIN: the TV must show the current one, not the one it started with. */
    private val onPinChange: (String) -> Unit = {},
) {
    sealed interface Result {
        data object Denied : Result
        data class Ok(val token: String, val fresh: Boolean) : Result
    }

    @Volatile var pin: String = newPin(); private set
    private var fails = 0

    fun rotatePin() { pin = newPin(); fails = 0; onPinChange(pin) }

    @Synchronized
    fun authorize(token: String?, pinTry: String?): Result {
        val saved = store.token
        if (token != null && saved != null && eq(token, saved)) return Result.Ok(saved, fresh = false)
        if (pinTry != null && fails < MAX_PIN_FAILS) {
            if (eq(pinTry, pin)) {
                val t = saved ?: newToken().also { store.token = it }
                rotatePin()
                return Result.Ok(t, fresh = true)
            }
            fails++
        }
        return Result.Denied
    }

    private fun newPin() = "%06d".format(rng.nextInt(1_000_000))
    private fun newToken() = ByteArray(16).also(rng::nextBytes).joinToString("") { "%02x".format(it) }
    private fun eq(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    companion object { const val MAX_PIN_FAILS = 5 }
}
