package com.kirbyletsgo.snesduo

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Unit tests run against the debug variant, which installs beside the release (Plan 8). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class DebugVariantTest {
    @Test fun `debug builds have their own application id`() {
        assertEquals("com.kirbyletsgo.snesduo.debug", BuildConfig.APPLICATION_ID)
    }

    @Test fun `and their own label`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertEquals("SNES Duo (debug)", context.applicationInfo.loadLabel(context.packageManager).toString())
    }
}
