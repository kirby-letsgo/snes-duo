package com.kirbyletsgo.snesduo.ui

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ControllerNavTest {
    @Test fun `A confirms and B goes back`() {
        assertEquals(KeyEvent.KEYCODE_DPAD_CENTER, ControllerNav.navigationKeyFor(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(KeyEvent.KEYCODE_BACK, ControllerNav.navigationKeyFor(KeyEvent.KEYCODE_BUTTON_B))
    }

    @Test fun `Start confirms`() {
        assertEquals(KeyEvent.KEYCODE_DPAD_CENTER, ControllerNav.navigationKeyFor(KeyEvent.KEYCODE_BUTTON_START))
    }

    @Test fun `other keys are left alone`() {
        assertNull(ControllerNav.navigationKeyFor(KeyEvent.KEYCODE_DPAD_UP))
        assertNull(ControllerNav.navigationKeyFor(KeyEvent.KEYCODE_BUTTON_X))
        assertNull(ControllerNav.navigationKeyFor(KeyEvent.KEYCODE_BUTTON_Y))
        assertNull(ControllerNav.navigationKeyFor(KeyEvent.KEYCODE_BUTTON_SELECT))
    }
}
