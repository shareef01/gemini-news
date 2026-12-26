package com.aus.gemini01.ui

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SearchTextFieldTest {
    @get:Rule
    val compose = createComposeRule()

    private val query = MutableStateFlow("")

    @Test
    fun `letters typed before the query comes back are kept`() {
        var typed = ""
        showField(onQueryChange = { typed = it })
        val field = compose.onNode(hasSetTextAction())

        "Ukraine".forEach { field.performTextInput(it.toString()) }
        field.assertTextContains("Ukraine")

        query.value = typed
        compose.waitForIdle()
        field.assertTextContains("Ukraine")
    }

    @Test
    fun `changes made elsewhere reach the field`() {
        showField()
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("typed")

        query.value = "spoken words"
        compose.waitForIdle()
        field.assertTextContains("spoken words")

        query.value = ""
        compose.waitForIdle()
        field.performTextInput("new")
        compose.waitForIdle()
        assertEquals("new", query.value)
    }

    private fun showField(onQueryChange: (String) -> Unit = { query.value = it }) = compose.setContent {
        SearchTextField(query = query, onQueryChange = onQueryChange, onSearch = {})
    }
}
