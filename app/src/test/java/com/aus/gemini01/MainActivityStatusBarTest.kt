package com.aus.gemini01

import androidx.core.view.WindowCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class MainActivityStatusBarTest {
    @Test
    @Config(qualifiers = "notnight")
    fun `light theme uses dark status bar icons`() = assertDarkIcons(true)

    @Test
    @Config(qualifiers = "night")
    fun `dark theme uses light status bar icons`() = assertDarkIcons(false)

    private fun assertDarkIcons(expected: Boolean) {
        val window = Robolectric.buildActivity(MainActivity::class.java).create().get().window
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        assertEquals(expected, bars.isAppearanceLightStatusBars)
    }
}
