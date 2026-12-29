package com.handfree.app.data

import com.handfree.app.agent.*
import org.junit.Assert.*
import org.junit.Test

class PersonalLibraryTest {
    private val home = ScreenSnapshot("pkg", listOf(
        ScreenNode(1, "Battery", "settings:battery", "android.widget.TextView", clickable = true, bounds = Bounds(10, 10, 200, 100)),
        ScreenNode(2, "About phone", "settings:about", "android.widget.TextView", clickable = true, bounds = Bounds(10, 110, 200, 200)),
    ), width = 500, height = 1000, treeComplete = true)
    private val next = ScreenSnapshot("pkg", listOf(
        ScreenNode(1, "Battery saver", bounds = Bounds(10, 10, 200, 100)),
        ScreenNode(2, "About phone", "settings:about", "android.widget.TextView", clickable = true, bounds = Bounds(10, 110, 200, 200)),
    ), width = 500, height = 1000, treeComplete = true)
    private val step = LearnedTap("Battery", "android.widget.TextView", "settings:battery", expected = "Battery saver")
    private val path = LearnedPath("pkg", 7, "bn-BD", listOf(step))

    @Test fun `private notes reject credentials links and long numbers`() {
        for (bad in listOf("password hunter", "https://example.com", "123456", "token abc", "\u202efile")) {
            assertFalse(bad, safeNote(bad, 100))
        }
        assertTrue(safeNote("প্রিয় রং নীল", 100))
    }

    @Test fun `saved workflow requires matching version locale and visible expected step`() {
        assertNotNull(path.next(home, 7, "bn-BD", 0))
        assertNull(path.next(home, 8, "bn-BD", 0))
        assertNull(path.next(home, 7, "en-US", 0))
        assertNull(path.next(home.copy(packageName = "other"), 7, "bn-BD", 0))
        val duplicate = home.copy(nodes = home.nodes + home.nodes.first().copy(id = 3, bounds = Bounds(10, 210, 200, 300)))
        assertNull(path.next(duplicate, 7, "bn-BD", 0))
        assertNull(path.next(next, 7, "bn-BD", 0))
        assertNull(path.next(home.copy(nodes = home.nodes.map { it.copy(viewId = "replaced") }), 7, "bn-BD", 0))
        assertNull(path.next(home.copy(nodes = home.nodes + ScreenNode(3, "", password = true)), 7, "bn-BD", 0))
        val variable = path.copy(steps = listOf(step.copy(variable = true)))
        assertNull(variable.next(home.copy(nodes = listOf(home.nodes.first().copy(label = "Overwrite"))), 7, "bn-BD", 0, "Overwrite"))
        assertTrue(variable.next(home, 7, "bn-BD", 0, "Battery")!!.sensitive)
        val second = LearnedPath("pkg", 7, "bn-BD", listOf(step, LearnedTap("About phone", "android.widget.TextView", "settings:about", expected = "Version")))
        assertNotNull(second.next(next, 7, "bn-BD", 1))
        assertNull(second.next(next.copy(nodes = next.nodes.map { it.copy(label = it.label + " changed") }), 7, "bn-BD", 1))
    }

    @Test fun `library updates and removal are bounded`() {
        val library = PersonalLibrary().remember("theme", "হালকা রং").teach("battery", path)
        assertEquals("হালকা রং", library.notes["theme"])
        assertNotNull(library.paths["battery"])
        assertEquals(1, library.teach("battery", path).paths.size)
        assertTrue(library.forgetPath("battery").paths.isEmpty())
        assertNotNull(library.selectMedia("content://docs/1", "clip.mp4").mediaUri)
        assertNotNull(runCatching { library.selectMedia("file:///sdcard/a", "a") }.exceptionOrNull())
    }
}
