package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val BRIDGE_REPLY_TIMEOUT_MS = 3_000L

/** A page that stops answering (for example, a view that was torn down) must not hold the caller indefinitely. */
internal suspend fun awaitBridgeReply(register: ((String?) -> Unit) -> Unit): String? =
    withTimeoutOrNull(BRIDGE_REPLY_TIMEOUT_MS) {
        suspendCancellableCoroutine<String?> { cont ->
            try { register { value -> if (cont.isActive) cont.resume(value) } }
            catch (_: Exception) { if (cont.isActive) cont.resume(null) }
        }
    }
