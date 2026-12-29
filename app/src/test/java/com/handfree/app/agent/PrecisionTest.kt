package com.handfree.app.agent

import org.junit.Assert.*
import org.junit.Test

class PrecisionTest {
    @Test fun `slider maps percentages and rounds integral ranges`() {
        val float = Slider(0f, 10f, 5f, false)
        assertEquals(50, float.percentage)
        assertEquals(7.5f, float.target(75f), .0001f)
        val integral = Slider(0f, 10f, 5f, true)
        assertEquals(8f, integral.target(75f), .0001f)
        val action = DeviceAction("set_progress", "adjust", nodeId = 1, percent = 75f)
        assertNull(action.validationError())
        assertNotNull(action.copy(percent = 101f).validationError())
        assertNotNull(DeviceAction("tap", "tap", nodeId = 1, percent = 50f).validationError())
    }

    @Test fun `grid refines within current frames and validates drag boundaries`() {
        val screen = ScreenSnapshot("app", emptyList(), width = 1000, height = 2000, treeComplete = true)
        val grid = TargetGrid(screen, Bounds(100, 200, 1000, 1100), 100)
        assertNotNull(grid.cell(9))
        assertNull(grid.cell(10))
        val first = grid.zoom(1, 150)!!
        assertEquals(Bounds(100, 200, 400, 500), first.region)
        assertFalse(first.current(screen.copy(width = 2000, height = 1000), 155))
        assertFalse(first.current(screen.copy(windowId = 8), 155))
        assertNotNull(first.zoom(9, 200)?.tap(1))
        assertNull(grid.zoom(1, 20_000))
        assertNull(grid.zoom(1, 200)?.zoom(1, 200)?.zoom(1, 200)?.zoom(1, 200))
        assertNotNull(DeviceAction("drag", "drag", nodeId = 1, startX = .5f, startY = .5f, endX = .5f, endY = .5f).validationError())
        val drag = DeviceAction("drag", "drag", nodeId = 1, startX = .3f, startY = .3f, endX = .35f, endY = .3f)
        assertNotNull(drag.copy(endX = .8f).validationError())
        assertNotNull(drag.copy(kind = "swipe", nodeId = null).validationError())
        assertNull(drag.validationError())
        val node = ScreenNode(1, "image", bounds = Bounds(100, 100, 900, 900))
        assertTrue(node.bounds.encloses(drag, screen))
        assertFalse(node.bounds.encloses(drag.copy(endX = .95f), screen))
        assertEquals(ActionRisk.Confirm, ActionPolicy.assess(drag, screen.copy(nodes = listOf(node))).risk)
        val review = ActionPolicy.assess(drag.copy(endY = .5f), screen.copy(nodes = listOf(node)))
        assertEquals(ActionRisk.UserOnly, review.risk)
    }

    @Test fun `precision actions require a current non-password target and approval`() {
        val slider = ScreenNode(1, "Volume", bounds = Bounds(100, 100, 900, 200), enabled = true, slider = Slider(0f, 100f, 20f, true))
        val screen = ScreenSnapshot("app", listOf(slider), width = 1000, height = 2000, treeComplete = true)
        val progress = DeviceAction("set_progress", "volume", nodeId = 1, percent = 55f)
        assertEquals(ActionRisk.Confirm, ActionPolicy.assess(progress, screen).risk)
        val secret = screen.copy(nodes = listOf(slider, ScreenNode(2, "x", password = true)))
        assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(progress, secret).risk)
        val zoom = DeviceAction("zoom_in", "zoom", nodeId = 1)
        assertEquals(ActionRisk.Confirm, ActionPolicy.assess(zoom, screen).risk)
    }
}
