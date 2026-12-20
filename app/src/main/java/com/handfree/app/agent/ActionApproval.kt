package com.handfree.app.agent

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.withTimeoutOrNull

/** Created only by the local confirmation flow, never by model/tool arguments. */
class ActionApproval private constructor(
    private val action: DeviceAction,
    private val screen: ScreenSnapshot,
    private val expired: () -> Boolean,
) {
    private val used = AtomicBoolean(false)

    fun consume(action: DeviceAction, screen: ScreenSnapshot): Boolean =
        used.compareAndSet(false, true) && this.action == action && this.screen.sameCompleteScreenAs(screen) && !expired()

    companion object {
        const val TIMEOUT_MILLIS = 60_000L

        suspend fun request(
            action: DeviceAction,
            screen: ScreenSnapshot,
            elapsedRealtime: () -> Long,
            confirm: suspend () -> Boolean,
        ): ActionApproval? {
            if (!screen.treeComplete) return null
            val started = elapsedRealtime()
            fun expired() = elapsedRealtime() - started >= TIMEOUT_MILLIS
            if (withTimeoutOrNull(TIMEOUT_MILLIS) { confirm() } != true || expired()) return null
            return ActionApproval(action, screen, ::expired)
        }
    }
}
