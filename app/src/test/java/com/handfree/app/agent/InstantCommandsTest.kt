package com.handfree.app.agent

import org.junit.Assert.*
import org.junit.Test

class InstantCommandsTest {
    @Test fun `exact global navigation bypasses the planner`() {
        assertEquals("home", InstantCommands.match("হোমে যাও")?.action?.kind)
        assertEquals("back", InstantCommands.match("Go back.")?.action?.kind)
        assertTrue(InstantCommands.canStartEarly("go home"))
        assertFalse(InstantCommands.canStartEarly("scroll down"))
        assertFalse(InstantCommands.canStartEarly("open YouTube"))
        assertNull(InstantCommands.match("go home and open YouTube"))
    }

    @Test fun `English and Bengali scroll phrases map to direction and bounded repeat count`() {
        val english = InstantCommands.match("Scroll down three lines")!!
        assertEquals("down", english.action.direction)
        assertEquals(3, english.repeat)
        assertEquals("up", InstantCommands.match("scroll up 2")!!.action.direction)
        assertEquals(2, InstantCommands.match("scroll up 2")!!.repeat)

        val bengali = InstantCommands.match("নিচে স্ক্রল করো দুই বার")!!
        assertEquals("down", bengali.action.direction)
        assertEquals(2, bengali.repeat)
        assertEquals("up", InstantCommands.match("উপরে স্ক্রল করো")!!.action.direction)
        assertEquals(4, InstantCommands.match("স্ক্রল উপরে চার ধাপ")!!.repeat)
        assertEquals(3, InstantCommands.match("নিচে স্ক্রল করো ৩ বার")!!.repeat)
        assertNull(InstantCommands.match("নিচে নামার গান চালাও"))
        assertNull(InstantCommands.match("scroll down and open YouTube"))
    }

    @Test fun `single installed app launch is local while multi-step app request stays with planner`() {
        val apps = mapOf("YouTube" to "com.google.android.youtube", "সেটিংস" to "com.android.settings")
        val resolver: (String) -> String? = { label ->
            apps.entries.firstOrNull { it.key.equals(label.trim(), ignoreCase = true) }?.value
        }
        val launch = InstantCommands.match("open youtube", resolver)!!
        assertEquals("launch_app", launch.action.kind)
        assertEquals("com.google.android.youtube", launch.action.packageName)
        assertEquals("com.android.settings", InstantCommands.match("সেটিংস অ্যাপ খোলো", resolver)?.action?.packageName)
        assertEquals("com.google.android.youtube", InstantCommands.match("Hey Hand Free, open YouTube", resolver)?.action?.packageName)
        assertNull(InstantCommands.match("open YouTube"))
        assertNull(InstantCommands.match("open Unknown", resolver))
        assertNull(InstantCommands.match("open YouTube and search music", resolver))
    }
}
