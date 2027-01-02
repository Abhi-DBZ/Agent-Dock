package com.agentdock.app

import android.content.ClipboardManager
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.agentdock.app.ui.Skin
import com.agentdock.app.ui.StairShape
import com.agentdock.app.ui.contrast
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The themes, and the card of a note. */
class LookTest : PhoneTest() {
    private fun line(type: String, text: String) = JSONObject().put("type", type).put("message", JSONObject().put("id", "m1").put("role", type)
        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))).toString()

    @Test fun everyThemeShowsEveryPage() {
        for (look in Skin.entries) for ((mode, black) in listOf(1 to false, 2 to false, 2 to true)) {
            val name = "70-${look.name.lowercase()}-$mode-$black"
            rule.runOnUiThread { app.settings.setLook(look.ordinal); app.settings.setThemeMode(mode); app.settings.setPureBlack(black); app.show(null) }
            shows("What should we work on?"); shows("Portfolio page"); picture("$name-start")
            rule.runOnUiThread { app.show(app.chats.past("my-website", "old")) }
            shows("Your page is ready"); picture("$name-chat")
            val bars = androidx.core.view.WindowCompat.getInsetsController(rule.activity.window, rule.activity.window.decorView)
            assertEquals("$name: dark signs only on a light page", mode == 1 && look.turnsLight, bars.isAppearanceLightStatusBars)
        }
    }

    @Test fun choosesATheme() {
        rule.runOnUiThread { app.settings.setThemeMode(2); app.inSettings = true }
        shows("Storage and backup"); rule.onNodeWithText("Look").performClick()
        shows("Colour"); rule.onNodeWithText("Theme").performClick()
        shows("Pixel game"); picture("71-themes")
        rule.onNodeWithText("Matrix").performScrollTo().performClick()
        rule.waitUntil(5_000) { app.settings.look.value == Skin.MATRIX.ordinal }
        shows("Moving background"); gone("Pitch black"); gone("Light or dark"); gone("Colour"); picture("71-matrix-settings")
        rule.onNodeWithText("Moving background").performClick()
        rule.waitUntil(5_000) { !app.settings.moving.value }
        rule.onNodeWithText("Theme").performClick(); shows("Classic")
        rule.onNodeWithText("Classic").performScrollTo().performClick()
        shows("Light or dark"); shows("Pitch black"); shows("Colour")
    }

    @Test fun everythingCanBeRead() {
        for (look in Skin.entries - Skin.CLASSIC) for ((dark, black) in listOf(false to false, true to false, true to true)) {
            val cs = look.colours(look.dark(dark), black)
            fun reads(what: String, ink: Color, back: Color, least: Float) = contrast(ink, back).let { assertTrue("$look, dark $dark, black $black: $what has only $it", it >= least) }
            for (back in listOf(cs.surface, cs.surfaceContainerLow, cs.surfaceContainerHigh, cs.surfaceContainerHighest, cs.secondaryContainer)) {
                reads("text", cs.onSurface, back, 6f); reads("quiet text", cs.onSurfaceVariant, back, 4f); reads("main colour", cs.primary, back, 4f)
            }
            reads("button", cs.onPrimary, cs.primary, 4.5f); reads("bubble", cs.onPrimaryContainer, cs.primaryContainer, 4.5f)
        }
    }

    @Test fun cornersGoDownInSteps() {
        val shape = StairShape(6.dp)
        val drawn = shape.createOutline(Size(100f, 50f), LayoutDirection.Ltr, Density(1f)) as Outline.Generic
        assertEquals(Size(100f, 50f), drawn.path.getBounds().size)
        assertEquals(shape, StairShape(6.dp))
        assertTrue(StairShape(0.dp).createOutline(Size(9f, 9f), LayoutDirection.Ltr, Density(1f)) is Outline.Rectangle)
    }

    @Test fun copiesOnlyTheNote() {
        File(app.linux.projects, "chat-00000031").mkdirs()
        File(app.linux.chatFolder("chat-00000031").apply { mkdirs() }, "00000031-0000-4000-8000-000000000000.jsonl").writeText(
            line("user", "Write a note") + "\n" + line("assistant", "Send this:\n\n> Hi, here is the **signed** form.\n>\n> Thank you.\n\nThey will answer soon.") + "\n")
        rule.runOnUiThread { app.show(app.chats.past("chat-00000031", "00000031-0000-4000-8000-000000000000")) }
        shows("They will answer soon"); shows("here is the signed form"); picture("72-note")
        rule.onNodeWithContentDescription("Copy this note").performClick()
        val got = app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertEquals("Hi, here is the signed form.\n\nThank you.", got)
        assertTrue(rule.onAllNodesWithText("**", substring = true).fetchSemanticsNodes().isEmpty())
    }
}
