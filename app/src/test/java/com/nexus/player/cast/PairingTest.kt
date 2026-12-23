package com.nexus.player.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingTest {
    private class Mem : PairStore { override var token: String? = null }
    private val store = Mem()
    private val p = Pairing(store)

    @Test fun noCredentialsDenied() = assertEquals(Pairing.Result.Denied, p.authorize(null, null))

    @Test fun rightPinPairsOnceAndRotates() {
        val pin = p.pin
        val r = p.authorize(null, pin) as Pairing.Result.Ok
        assertTrue(r.fresh)
        assertEquals(r.token, store.token)
        assertEquals(Pairing.Result.Denied, p.authorize(null, pin)) // old PIN is dead
    }

    @Test fun tokenAuthorizesAfterPairing() {
        val t = (p.authorize(null, p.pin) as Pairing.Result.Ok).token
        val again = p.authorize(t, null) as Pairing.Result.Ok
        assertEquals(t, again.token)
        assertEquals(false, again.fresh)
    }

    /** Regression: the TV kept showing the used PIN after the first pairing. */
    @Test fun newPinIsPublishedAfterPairing() {
        var shown = ""
        val q = Pairing(Mem(), onPinChange = { shown = it })
        q.authorize(null, q.pin)
        assertEquals(q.pin, shown)
    }

    @Test fun wrongTokenDenied() {
        p.authorize(null, p.pin)
        assertEquals(Pairing.Result.Denied, p.authorize("deadbeef", null))
    }

    @Test fun pinLocksAfterFiveFailures() {
        val real = p.pin
        val wrong = if (real == "000000") "000001" else "000000"
        repeat(Pairing.MAX_PIN_FAILS) { assertEquals(Pairing.Result.Denied, p.authorize(null, wrong)) }
        assertEquals(Pairing.Result.Denied, p.authorize(null, real)) // locked even for the right PIN
        p.rotatePin()
        assertTrue(p.authorize(null, p.pin) is Pairing.Result.Ok)
    }
}
