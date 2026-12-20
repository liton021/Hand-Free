package com.handfree.app.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AgentEngineTest {
    private val screen = ScreenSnapshot("example.app", listOf(ScreenNode(1, "Search", clickable = true)))

    private class FakeDevice(private val screens: List<ScreenSnapshot>) : DeviceController {
        var observations = 0
        val actions = mutableListOf<DeviceAction>()
        override suspend fun observe() = screens[(observations++).coerceAtMost(screens.lastIndex)]
        override suspend fun execute(action: DeviceAction, observed: ScreenSnapshot, approval: ActionApproval?): ActionResult {
            if (ActionPolicy.assess(action, observed).risk == ActionRisk.Confirm) {
                assertTrue("Confirmed actions must carry a usable approval", approval?.consume(action, observed) == true)
                assertFalse("An approval cannot be consumed twice", approval?.consume(action, observed) == true)
            }
            actions += action
            return ActionResult(true, "accepted")
        }
    }

    private fun call(action: DeviceAction, id: String = "call_1") = ToolCall(id, function = ToolFunction("perform_action", Json.encodeToString(action)))
    private fun reply(action: DeviceAction) = ChatMessage("assistant", toolCalls = listOf(call(action)))

    @Test fun `observes the result before asking the model for the next step`() = runTest {
        val changed = screen.copy(nodes = listOf(ScreenNode(1, "Results loaded")))
        val device = FakeDevice(listOf(screen, changed))
        val requests = mutableListOf<List<ChatMessage>>()
        val model = AgentModel { messages ->
            requests += messages
            if (requests.size == 1) reply(DeviceAction("tap", "সার্চ খুলছি", nodeId = 1))
            else ChatMessage("assistant", "পেয়েছি।")
        }
        val result = AgentEngine(model, device, { true }, {}, settleMillis = 0).run("সার্চ করো")
        assertEquals("পেয়েছি।", result)
        assertEquals(2, device.observations)
        assertEquals(1, device.actions.size)
        assertTrue(requests[1].last().content!!.contains("Results loaded"))
        assertEquals(1, requests[1].count { it.content?.contains("Current observation") == true })
        assertTrue(requests[1].any { it.role == "tool" && it.content!!.contains("success=true") })
    }

    @Test fun `streamed action is performed once and verified on a fresh observation`() = runTest {
        val changed = screen.copy(nodes = listOf(ScreenNode(1, "Home screen")))
        val device = FakeDevice(listOf(screen, changed))
        val action = DeviceAction("tap", "সার্চ খুলছি", nodeId = 1)
        val call = call(action)
        var requests = 0
        val deltas = mutableListOf<String>()
        val model = object : StreamingAgentModel {
            override suspend fun streamNext(
                messages: List<ChatMessage>,
                onText: (String) -> Unit,
            ): ChatMessage {
                if (requests++ == 0) {
                    onText("খুলছি")
                    return ChatMessage("assistant", toolCalls = listOf(call))
                }
                assertTrue(messages.last().content!!.contains("Home screen"))
                onText("পেয়েছি।")
                return ChatMessage("assistant", "পেয়েছি।")
            }
        }
        assertEquals("পেয়েছি।", AgentEngine(model, device, { true }, {}, settleMillis = 0,
            onAssistantDelta = { deltas += it }).run("সার্চ খোলো"))
        assertEquals(listOf("খুলছি", "পেয়েছি।"), deltas)
        assertEquals(1, device.actions.size)
        assertEquals(2, device.observations)
    }

    @Test fun `event-based observation result is reused without another observe`() = runTest {
        val changed = screen.copy(nodes = listOf(ScreenNode(1, "Results loaded")))
        var observations = 0
        var settled = 0
        val device = object : DeviceController {
            override suspend fun observe(): ScreenSnapshot {
                observations++
                return screen
            }
            override suspend fun execute(action: DeviceAction, observed: ScreenSnapshot, approval: ActionApproval?) = ActionResult(true, "accepted")
            override suspend fun observeAfterAction(previous: ScreenSnapshot, millis: Long): ScreenSnapshot {
                settled++
                assertEquals(screen, previous)
                return changed
            }
        }
        var requests = 0
        val model = AgentModel { messages ->
            if (requests++ == 0) reply(DeviceAction("tap", "সার্চ খুলছি", nodeId = 1))
            else {
                assertTrue(messages.last().content!!.contains("Results loaded"))
                ChatMessage("assistant", "পেয়েছি।")
            }
        }
        assertEquals("পেয়েছি।", AgentEngine(model, device, { true }, {}, settleMillis = 10).run("সার্চ করো"))
        assertEquals(1, observations)
        assertEquals(1, settled)
    }

    @Test fun `incomplete streamed turn prevents device actions`() = runTest {
        val device = FakeDevice(listOf(screen))
        val model = object : StreamingAgentModel {
            override suspend fun streamNext(messages: List<ChatMessage>, onText: (String) -> Unit): ChatMessage {
                onText("শুরু")
                throw ProviderException("incomplete")
            }
        }
        assertTrue(runCatching {
            AgentEngine(model, device, { true }, {}, settleMillis = 0).run("কাজ")
        }.exceptionOrNull() is ProviderException)
        assertTrue(device.actions.isEmpty())
    }

    @Test fun `declining a sensitive action ends the task without a tap`() = runTest {
        val device = FakeDevice(listOf(screen.copy(nodes = listOf(ScreenNode(1, "Send", clickable = true)))))
        var approvals = 0
        val engine = AgentEngine(AgentModel { reply(DeviceAction("tap", "মেসেজ পাঠাব", nodeId = 1)) }, device,
            { approvals++; false }, {}, settleMillis = 0)
        assertEquals("অনুমতি পাওয়া যায়নি। কাজটি বাতিল হয়েছে।", engine.run("মেসেজ পাঠাও"))
        assertEquals(1, approvals)
        assertTrue(device.actions.isEmpty())
    }

    @Test fun `confirmed sensitive action runs exactly once`() = runTest {
        val device = FakeDevice(listOf(screen))
        var requests = 0
        var approvals = 0
        val model = AgentModel {
            if (requests++ == 0) reply(DeviceAction("tap", "পাঠাব", 1, sensitive = true)) else ChatMessage("assistant", "হয়েছে")
        }
        AgentEngine(model, device, { approvals++; true }, {}, settleMillis = 0).run("পাঠাও")
        assertEquals(1, approvals)
        assertEquals(1, device.actions.size)
    }

    @Test fun `parallel tool calls are rejected without performing either action`() = runTest {
        val device = FakeDevice(listOf(screen))
        var requests = 0
        val action = DeviceAction("tap", "ক্লিক", 1)
        val model = AgentModel { messages ->
            if (requests++ == 0) ChatMessage("assistant", toolCalls = listOf(call(action, "a"), call(action, "b")))
            else {
                assertEquals(2, messages.count { it.role == "tool" })
                ChatMessage("assistant", "থেমেছি")
            }
        }
        AgentEngine(model, device, { true }, {}, settleMillis = 0).run("কাজ করো")
        assertTrue(device.actions.isEmpty())
    }

    @Test fun `invalid model actions stop at the failure limit`() = runTest {
        val device = FakeDevice(listOf(screen))
        var requests = 0
        val model = AgentModel { requests++; reply(DeviceAction("execute_shell", "unsupported")) }
        AgentEngine(model, device, { true }, {}, settleMillis = 0).run("কাজ করো")
        assertEquals(4, requests)
        assertTrue(device.actions.isEmpty())
    }

    @Test fun `cancelling while waiting for the model prevents later device actions`() = runTest {
        val device = FakeDevice(listOf(screen))
        val response = CompletableDeferred<ChatMessage>()
        val engine = AgentEngine(AgentModel { response.await() }, device, { true }, {}, settleMillis = 0)
        val job = launch { engine.run("কাজ করো") }
        runCurrent()
        job.cancelAndJoin()
        response.complete(reply(DeviceAction("tap", "ক্লিক", 1)))
        runCurrent()
        assertTrue(device.actions.isEmpty())
    }

    @Test fun `password actions are not executed even with model authorization`() = runTest {
        val device = FakeDevice(listOf(screen.copy(nodes = listOf(ScreenNode(1, "secret", password = true, editable = true)))))
        val model = AgentModel { reply(DeviceAction("type_text", "লিখছি", 1, text = "1234")) }
        AgentEngine(model, device, { true }, {}, settleMillis = 0).run("লিখো")
        assertTrue(device.actions.isEmpty())
    }

    @Test fun `confirmation receives the bound summary and notify actions are reported`() = runTest {
        val chat = ScreenSnapshot("com.example.chat", listOf(ScreenNode(1, "Send", clickable = true)), availableApps = "Chat=com.example.chat")
        val device = FakeDevice(listOf(chat))
        var requests = 0
        val summaries = mutableListOf<String>()
        val notices = mutableListOf<String>()
        val model = AgentModel {
            when (requests++) {
                0 -> reply(DeviceAction("open_url", "ডকুমেন্ট খুলি", url = "https://example.com/doc"))
                1 -> reply(DeviceAction("tap", "পাঠাব", 1))
                else -> ChatMessage("assistant", "হয়েছে")
            }
        }
        AgentEngine(model, device, { summaries += it; true }, {}, settleMillis = 0, onNotify = { notices += it }).run("পাঠাও")
        assertEquals(listOf("অ্যাপ: Chat\nস্ক্রিনে: Send\nপাঠাব"), summaries)
        assertEquals(1, notices.size)
        assertTrue(notices.single().startsWith("অ্যাপ: Chat\n"))
        assertEquals(listOf("open_url", "tap"), device.actions.map { it.kind })
    }

    @Test fun `each action gets its own settle window`() = runTest {
        val waits = mutableListOf<Long>()
        val device = object : DeviceController {
            override suspend fun observe() = screen
            override suspend fun execute(action: DeviceAction, observed: ScreenSnapshot, approval: ActionApproval?) = ActionResult(true, "ok")
            override suspend fun observeAfterAction(previous: ScreenSnapshot, millis: Long): ScreenSnapshot {
                waits += millis
                return screen.copy(nodes = listOf(ScreenNode(1, "next $millis")))
            }
        }
        var requests = 0
        val model = AgentModel {
            when (requests++) {
                0 -> reply(DeviceAction("scroll", "স্ক্রল", direction = "down"))
                1 -> reply(DeviceAction("press_enter", "সার্চ", 1))
                else -> ChatMessage("assistant", "শেষ")
            }
        }
        AgentEngine(model, device, { true }, {}).run("কাজ")
        assertEquals(listOf(320L, 800L), waits)
    }
}
