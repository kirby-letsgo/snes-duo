package com.kirbyletsgo.snesduo

import android.app.Application
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class LauncherIconTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test fun `the app's icon is the adaptive launcher icon`() {
        assertEquals(R.mipmap.ic_launcher, context.applicationInfo.icon)
    }

    @Test fun `it has a background, a foreground and a monochrome layer for themed icons`() {
        val icon = checkNotNull(context.getDrawable(R.mipmap.ic_launcher)) as AdaptiveIconDrawable
        assertNotNull(icon.background)
        assertNotNull(icon.foreground)
        assertNotNull(icon.monochrome)
    }
}
