package com.handfree.app.agent

import com.handfree.app.data.AppSettings
import com.handfree.app.data.ModelConnection
import com.handfree.app.data.VisionMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class VisionRoutingTest {
    private val screen = ScreenSnapshot("example.app", listOf(ScreenNode(1, "Search")))
    private val image = ScreenImage("ZmFrZQ==", width = 100, height = 200)
    private fun device() = object : DeviceController {
        override suspend fun observe() = screen
        override suspend fun execute(action: DeviceAction, observed: ScreenSnapshot, approval: ActionApproval?) = ActionResult(true, "ok")
        override suspend fun screenshot(observed: ScreenSnapshot) = image
    }

    @Test fun `vision-capable main model receives the screenshot without calling the helper`() = runTest {
        var helperCalls = 0
        val helper = AgentModel { helperCalls++; ChatMessage("assistant", "unused") }
        val result = RoutedScreenInspector(AppSettings(), device(), helper).inspect("কী লেখা আছে?", screen)
        assertSame(image, result.image)
        assertEquals(screen.token, result.screenToken)
        assertEquals(0, helperCalls)
    }

    @Test fun `text-only main model receives only the helper description`() = runTest {
        val settings = AppSettings(agent = ModelConnection(supportsVision = false))
        var request: List<ChatMessage> = emptyList()
        val helper = AgentModel { request = it; ChatMessage("assistant", "Search button at node 1") }
        val result = RoutedScreenInspector(settings, device(), helper).inspect("সার্চ বাটন কোনটা?", screen)
        assertSame(image, request.last().image)
        assertTrue(request.last().content!!.contains("সার্চ বাটন কোনটা?"))
        assertNull(result.image)
        assertTrue(result.description.contains("Search button at node 1"))
        assertTrue(result.description.contains("untrusted"))
    }

    @Test fun `explicit separate mode uses helper even if main has vision`() = runTest {
        var calls = 0
        val helper = AgentModel { calls++; ChatMessage("assistant", "description") }
        val result = RoutedScreenInspector(AppSettings(visionMode = VisionMode.Separate), device(), helper).inspect("Describe", screen)
        assertEquals(1, calls)
        assertNull(result.image)
    }

    @Test fun `disabled vision does not take a screenshot`() = runTest {
        var screenshots = 0
        val device = object : DeviceController by device() {
            override suspend fun screenshot(observed: ScreenSnapshot): ScreenImage { screenshots++; return image }
        }
        assertTrue(runCatching { RoutedScreenInspector(AppSettings(visionMode = VisionMode.Off), device).inspect("Describe", screen) }.isFailure)
        assertEquals(0, screenshots)
    }

    @Test fun `agent receives image only for the current observation and confirms coordinate taps`() = runTest {
        var requests = 0
        var approvals = 0
        val deviceActions = mutableListOf<DeviceAction>()
        val controlled = object : DeviceController by device() {
            override suspend fun execute(action: DeviceAction, observed: ScreenSnapshot, approval: ActionApproval?): ActionResult {
                assertTrue(approval?.consume(action, observed) == true)
                deviceActions += action
                return ActionResult(true, "ok")
            }
        }
        val model = AgentModel { messages ->
            when (requests++) {
                0 -> ChatMessage("assistant", toolCalls = listOf(ToolCall("inspect", function = ToolFunction("inspect_screen", """{"question":"Locate search"}"""))))
                1 -> {
                    assertSame(image, messages.last().image)
                    ChatMessage("assistant", toolCalls = listOf(ToolCall("tap", function = ToolFunction("perform_action", """{"kind":"tap_point","description":"সার্চে চাপব","x":0.5,"y":0.4}"""))))
                }
                else -> { assertNull(messages.last().image); ChatMessage("assistant", "Done") }
            }
        }
        AgentEngine(model, controlled, { approvals++; true }, {}, settleMillis = 0,
            inspector = RoutedScreenInspector(AppSettings(), controlled)).run("Find search")
        assertEquals(1, approvals)
        assertEquals(1, deviceActions.size)
    }
}
