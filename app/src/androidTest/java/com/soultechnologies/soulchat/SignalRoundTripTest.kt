package com.soultechnologies.soulchat

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.soultechnologies.soulchat.net.SignalEngine
import com.soultechnologies.soulchat.net.SignalStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject

/**
 * The proof that matters: two independent accounts, each with keys made in this process,
 * a message sealed by one and opened by the other.
 */
@RunWith(AndroidJUnit4::class)
class SignalRoundTripTest {

    private val ctx: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun engine(name: String, mnemonic: List<String>): SignalEngine {
        val store = SignalStore(ctx, "test-$name", { mnemonic })
        val prefs = ctx.getSharedPreferences("test-$name", Context.MODE_PRIVATE)
        val e = SignalEngine(store, prefs)
        e.ensureKeys()
        return e
    }

    private val aWords = "abandon ability able about above absent absorb abstract absurd abuse access accident".split(" ")
    private val bWords = "zebra zoo wrong world word wood wolf woman wish wire winter window".split(" ")

    @Test
    fun messageFromOnePhoneOpensOnTheOther() {
        val a = engine("a", aWords)
        val b = engine("b", bWords)

        assertTrue("session from B's published bundle", a.processBundle(b.identityId(), b.bundle()))

        val text = "أهلاً من التليفون الأول"
        val env = a.encrypt(b.identityId(), text.toByteArray(Charsets.UTF_8))
        assertNotNull("envelope produced", env)

        val opened = b.decrypt(a.identityId(), env!!)
        assertNotNull("opened on the other account", opened)
        assertEquals(text, String(opened!!, Charsets.UTF_8))

        // the reply travels the ratchet back, with no new handshake
        val reply = b.encrypt(a.identityId(), "وصلت".toByteArray(Charsets.UTF_8))
        assertNotNull(reply)
        val replyOpened = a.decrypt(b.identityId(), reply!!)
        assertEquals("وصلت", String(replyOpened!!, Charsets.UTF_8))
    }

    @Test
    fun aChangedEnvelopeIsRefused() {
        val a = engine("c", aWords)
        val b = engine("d", bWords)
        assertTrue(a.processBundle(b.identityId(), b.bundle()))

        val env = a.encrypt(b.identityId(), "secret".toByteArray())!!
        val body = env.getString("b")
        val tampered = JSONObject(env.toString()).put("b", body.dropLast(4) + "AAAA")
        assertNull("a modified ciphertext must not open", b.decrypt(a.identityId(), tampered))
    }

    @Test
    fun identitiesDifferAndSurviveARestart() {
        val a = engine("e", aWords)
        val again = engine("e", aWords)
        assertEquals("same words, same identity", a.identityId(), again.identityId())

        val b = engine("f", bWords)
        assertFalse("different words, different identity", a.identityId() == b.identityId())
    }
}
