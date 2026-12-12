package com.smnexstudio.panelglass.feature.browser

import com.smnexstudio.panelglass.core.model.EngineId

/**
 * How long the reader lets one engine call run before it gives up on that viewport.
 *
 * The pipeline's own cap is 50 s, and the HTTP client under a cloud engine reads for 60 s: a provider that accepted the
 * request and then stalled therefore held the spinner for up to 50 s before the bar could show the failure and offer
 * its fix. A cloud engine gets 20 s instead. The on-device engines keep the longer cap: a local model on a small phone
 * is slow rather than stalled, and cutting it off would fail pages that were only being read carefully.
 *
 * Null means the pipeline's own [com.smnexstudio.panelglass.core.pipeline.TranslationPipeline.STAGE_TIMEOUT_MS].
 */
internal fun readerEngineTimeoutMs(engineId: EngineId): Long? = if (engineId.needsKey) CLOUD_WATCHDOG_MS else null

/** The reader's cap on one cloud engine call: long enough for a slow answer, short enough not to be a hang. */
internal const val CLOUD_WATCHDOG_MS = 20_000L
