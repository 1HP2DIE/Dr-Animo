package com.animo.app.ui.flow

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w411dp-h891dp")
class ComposeInfraSmokeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `compose rule runs on robolectric and clicks a button`() {
        compose.setContent {
            var clicks by remember { mutableStateOf(0) }
            Column {
                Text("Count: $clicks")
                Button(onClick = { clicks++ }) { Text("Tap me") }
            }
        }

        compose.onNodeWithText("Count: 0").assertIsDisplayed()
        compose.onNodeWithText("Tap me").performClick()
        compose.onNodeWithText("Count: 1").assertIsDisplayed()
    }
}
