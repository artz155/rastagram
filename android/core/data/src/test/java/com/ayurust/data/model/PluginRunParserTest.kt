package com.ayurust.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginRunParserTest {

    @Test
    fun parsesMenuSettingsResultAndIgnoresUnknownFields() {
        val raw = """
            {
              "result": {"ok": true},
              "menu": [
                {"id":"two","text":"Second","menuType":"chat","subtext":"sub","priority":2,"extra":"ignored"},
                {"id":"one","text":"First","menuType":"chat","priority":1}
              ],
              "settings": [
                {"kind":"Switch","title":"Toggle","subtitle":"Turn it on","key":"toggle","default":true}
              ],
              "unknown": 42
            }
        """.trimIndent()

        val output = PluginRunParser.parse(raw)

        assertEquals(raw, output.raw)
        assertEquals("""{"ok":true}""", output.result)
        assertNull(output.error)
        assertEquals(listOf("two", "one"), output.menu.map { it.id })
        assertEquals("Second", output.menu[0].text)
        assertEquals("sub", output.menu[0].subtext)
        assertEquals(2, output.menu[0].priority)
        assertEquals("Switch", output.settings.single().kind)
        assertEquals("Toggle", output.settings.single().title)
        assertEquals("Turn it on", output.settings.single().subtitle)
        assertEquals("true", output.settings.single().fields["default"])
        assertEquals("toggle", output.settings.single().key)
        assertTrue(output.settings.single().isSwitch)
        assertTrue(output.settings.single().isEditable)
    }

    @Test
    fun parsesSelectorValuesAndOptions() {
        val raw = """
            {
              "settings": [
                {
                  "kind": "Selector",
                  "text": "Mode",
                  "key": "mode",
                  "value": "safe",
                  "options": [
                    {"text": "Fast", "value": "fast"},
                    {"text": "Safe", "value": "safe"}
                  ]
                },
                {"kind": "Header", "text": "Section"}
              ]
            }
        """.trimIndent()

        val rows = PluginRunParser.parse(raw).settings

        assertEquals(2, rows.size)
        assertEquals("mode", rows[0].key)
        assertEquals("safe", rows[0].value)
        assertEquals("Safe", rows[0].optionText())
        assertEquals(2, rows[0].options.size)
        assertTrue(rows[0].isSelector)
        assertTrue(rows[0].isEditable)
        assertNull(rows[1].key)
        assertTrue(!rows[1].isEditable)
    }

    @Test
    fun settingsApplyEventKeepsJsonTypesAndEscaping() {
        val event = PluginRunParser.settingsApplyEvent(
            linkedMapOf(
                "enabled" to false,
                "label" to "a\"b",
                "retries" to 3,
            ),
        )

        assertEquals(
            """{"event":"settings_apply","args":[{"enabled":false,"label":"a\"b","retries":3}]}""",
            event,
        )
    }

    @Test
    fun nativePayloadWithoutListsStillParses() {
        val output = PluginRunParser.parse("""{"result":"ok"}""")

        assertEquals("ok", output.result)
        assertTrue(output.menu.isEmpty())
        assertTrue(output.settings.isEmpty())
    }

    @Test
    fun brokenJsonNeverThrows() {
        val broken = "{\"menu\": [{\"id\":"
        val output = PluginRunParser.parse(broken)

        assertEquals(broken, output.raw)
        assertNull(output.result)
        assertTrue(output.menu.isEmpty())
        assertTrue(output.settings.isEmpty())
    }

    @Test
    fun errorPayloadIsExposed() {
        val output = PluginRunParser.parse(
            """{"error":"LookupError: menu item not found: missing","trace":"..."}""",
        )

        assertEquals("LookupError: menu item not found: missing", output.error)
        assertNull(output.result)
    }

    @Test
    fun menuClickEventUsesExactJsonShape() {
        assertEquals(
            """{"event":"menu_click","args":["item-1"]}""",
            PluginRunParser.menuClickEvent("item-1"),
        )
        assertEquals(
            """{"event":"menu_click","args":["a\"b"]}""",
            PluginRunParser.menuClickEvent("a\"b"),
        )
    }
}
