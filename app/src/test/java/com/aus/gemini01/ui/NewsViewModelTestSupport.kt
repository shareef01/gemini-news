package com.aus.gemini01.ui

import android.os.Looper
import com.aus.gemini01.GeminiNewsApplication
import org.robolectric.Shadows.shadowOf

/** The application owns its repositories as `by lazy` values, so tests swap the delegate. */
internal fun GeminiNewsApplication.replaceLazy(property: String, value: Any) {
    GeminiNewsApplication::class.java.getDeclaredField("$property\$delegate").apply {
        isAccessible = true
        set(this@replaceLazy, lazyOf(value))
    }
}

/** Drives main-looper coroutines while background work completes. */
internal fun awaitCondition(timeoutMs: Long = 20_000, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        shadowOf(Looper.getMainLooper()).idle()
        if (condition()) return
        Thread.sleep(10)
    }
    throw AssertionError("Condition not met within ${timeoutMs}ms")
}

/** Gives work that must not have an effect the chance to have one. */
internal fun settle() = repeat(20) {
    shadowOf(Looper.getMainLooper()).idle()
    Thread.sleep(10)
}
