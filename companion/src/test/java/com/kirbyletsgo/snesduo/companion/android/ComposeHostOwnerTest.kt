package com.kirbyletsgo.snesduo.companion.android

import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ComposeHostOwnerTest {
    @Test fun `destroying an owner that was never attached does nothing`() {
        val owner = ComposeHostOwner()
        owner.destroy()
        owner.onHostStop()
        owner.onHostStart()
        assertEquals(Lifecycle.State.INITIALIZED, owner.lifecycle.currentState)
    }

    @Test fun `an attached owner follows its host and is destroyed once`() {
        val owner = ComposeHostOwner()
        owner.attach(View(ApplicationProvider.getApplicationContext()))
        owner.onHostStop()
        assertEquals(Lifecycle.State.CREATED, owner.lifecycle.currentState)
        owner.onHostStart()
        assertEquals(Lifecycle.State.RESUMED, owner.lifecycle.currentState)
        owner.destroy()
        owner.destroy()
        owner.onHostStart()
        assertEquals(Lifecycle.State.DESTROYED, owner.lifecycle.currentState)
        assertEquals(true, owner.isDestroyed)
    }
}
