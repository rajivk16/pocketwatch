package io.github.rajivk16.pocketwatch.ui

import android.content.Intent
import io.github.rajivk16.pocketwatch.model.PairingOffer
import io.github.rajivk16.pocketwatch.net.PairingResult

/** Release builds: no debug hooks. Every extra is ignored (see the debug source set for what they do there). */
object DebugHooks {
    /** Always null in release. */
    @Suppress("UNUSED_PARAMETER")
    fun offerAddress(intent: Intent?): Pair<String, Int>? = null

    /** Always null in release. */
    @Suppress("UNUSED_PARAMETER")
    fun fakeOffer(intent: Intent?): PairingOffer? = null

    /** Always null in release. */
    @Suppress("UNUSED_PARAMETER")
    fun fakeResult(intent: Intent?): PairingResult? = null

    /** Debug builds only. */
    fun tab(@Suppress("UNUSED_PARAMETER") intent: Intent?): String? = null
}
