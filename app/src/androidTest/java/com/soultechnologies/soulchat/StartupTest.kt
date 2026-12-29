package com.soultechnologies.soulchat

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.soultechnologies.soulchat.ui.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The path he hit on the phone: create an account, close the app, open it again.
 * Also checks that a message can actually be written to the store.
 */
@RunWith(AndroidJUnit4::class)
class StartupTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun openOnce() {
        val a = InstrumentationRegistry.getInstrumentation().startActivitySync(
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        a.finish()
    }

    @Test
    fun anAccountSurvivesClosingAndReopening() {
        Hub.init(ctx)
        if (!Hub.hasAccount) Hub.createAccount("اختبار")
        openOnce()
        openOnce()
        assertTrue(Hub.hasAccount)
    }

    @Test
    fun aMessageCanBeStoredAndRead() {
        Hub.init(ctx)
        if (!Hub.hasAccount) Hub.createAccount("اختبار")
        Hub.db.upsertContact("peer-for-test", "Peer", null)
        Hub.sendText("peer-for-test", "مرحبا")
        assertTrue(Hub.messages("peer-for-test").isNotEmpty())
    }
}
