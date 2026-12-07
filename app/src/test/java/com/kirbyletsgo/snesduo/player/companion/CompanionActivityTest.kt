package com.kirbyletsgo.snesduo.player.companion

import android.app.Activity
import android.app.Application
import com.kirbyletsgo.snesduo.companion.CompanionController
import com.kirbyletsgo.snesduo.companion.PackStyles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CompanionActivityTest {
    private val game = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val controller = CompanionController(PackStyles.builtInFrom(""))
    private val input = CompanionInput(onKey = { false }, onMotion = { false }, onBecameTop = {})
    private val log = mutableListOf<String>()
    private val events = object : CompanionActivity.Events {
        override fun onVisible(visible: Boolean) {
            log += "visible:$visible"
        }

        override fun onLost() {
            log += "lost"
        }
    }

    @Test fun `started without a session it finishes and is destroyed without throwing`() {
        val launched = Robolectric.buildActivity(CompanionActivity::class.java).setup()
        assertTrue(launched.get().isFinishing)
        launched.pause().stop().destroy()
        assertTrue(launched.get().isDestroyed)
    }

    @Test fun `started after its session was closed it finishes without throwing`() {
        val session = CompanionActivity.show(game, 0, controller, input, events)
        assertNotNull(session)
        CompanionActivity.close(session!!)
        val launched = Robolectric.buildActivity(CompanionActivity::class.java).setup()
        assertTrue(launched.get().isFinishing)
        launched.pause().stop().destroy()
        assertTrue(log.isEmpty())
    }

    @Test fun `reports start, stop and a close the game didn't ask for`() {
        CompanionActivity.show(game, 0, controller, input, events)
        val launched = Robolectric.buildActivity(CompanionActivity::class.java).setup()
        launched.pause().stop()
        launched.start().resume()
        launched.get().finish()
        launched.pause().stop().destroy()
        assertEquals(listOf("visible:true", "visible:false", "visible:true"), log.take(3))
        assertEquals("lost", log.last())
    }

    @Test fun `a close by the game is not reported as lost and clears only its own text hook`() {
        val session = CompanionActivity.show(game, 0, controller, input, events)!!
        val launched = Robolectric.buildActivity(CompanionActivity::class.java).setup()
        val hook = controller.onTextFocus
        val newer: (Boolean) -> Unit = {}
        controller.onTextFocus = newer // another window took the hook meanwhile
        CompanionActivity.close(session)
        launched.pause().stop().destroy()
        assertSame(newer, controller.onTextFocus)
        assertNotSame(hook, controller.onTextFocus)
        assertFalse(log.contains("lost"))
    }
}
