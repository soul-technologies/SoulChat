package com.soultechnologies.soulchat

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.soultechnologies.soulchat.core.Crypto
import com.soultechnologies.soulchat.net.SignalEngine
import com.soultechnologies.soulchat.net.SignalStore
import org.junit.Assert.assertArrayEquals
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

    /** Mirrors Hub's media chunking exactly: media leaves the app in 90 KB pieces, each sealed on its own. */
    private val chunk = 90_000

    @Test
    fun aPhotoAndAVoiceNoteSurviveTheSameTrip() {
        val a = engine("g", aWords)
        val b = engine("h", bWords)
        assertTrue("session from B's published bundle", a.processBundle(b.identityId(), b.bundle()))

        val marker = "SOULCHAT-PLAINTEXT-MARKER".toByteArray(Charsets.UTF_8)
        val photo = ByteArray(250_000) { i -> ((i * 31 + 7) % 251).toByte() }
        System.arraycopy(marker, 0, photo, 100_000, marker.size)
        val voice = ByteArray(60_000) { i -> ((i * 17 + 3) % 253).toByte() }
        System.arraycopy(marker, 0, voice, 30_000, marker.size)

        for ((label, bytes) in listOf("photo" to photo, "voice note" to voice)) {
            val total = (bytes.size + chunk - 1) / chunk
            val opened = java.io.ByteArrayOutputStream(bytes.size)
            var leaked = false
            for (i in 0 until total) {
                val part = bytes.copyOfRange(i * chunk, minOf(bytes.size, (i + 1) * chunk))
                val env = a.encrypt(b.identityId(), part)
                assertNotNull("$label chunk $i sealed", env)
                val wire = String(Crypto.unb64(env!!.getString("b")), Charsets.ISO_8859_1)
                if (wire.contains(String(marker, Charsets.ISO_8859_1))) leaked = true
                val back = b.decrypt(a.identityId(), env)
                assertNotNull("$label chunk $i opened on the other account", back)
                opened.write(back!!)
            }
            assertFalse("$label: the sealed bytes must not carry the plaintext", leaked)
            assertArrayEquals("$label: every byte comes back in order, across $total chunks", bytes, opened.toByteArray())
        }
    }
}
