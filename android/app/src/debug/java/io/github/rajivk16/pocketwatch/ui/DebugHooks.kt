package io.github.rajivk16.pocketwatch.ui

import android.content.Intent
import io.github.rajivk16.pocketwatch.model.PairingOffer
import io.github.rajivk16.pocketwatch.net.PairingFlow
import io.github.rajivk16.pocketwatch.net.PairingResult

/**
 * Debug builds only (the release source set has a version that returns null for everything): ways to drive the
 * pairing screen on an emulator, whose NAT hides the laptop's mDNS announcements.
 *
 *     # a real agent reached through the emulator's host alias: probed, then paired by the real flow
 *     adb shell am start -n io.github.rajivk16.pocketwatch/io.github.rajivk16.pocketwatch.MainActivity --es offer_host 10.0.2.2 --ei offer_port 8771
 *     # a made-up laptop and a canned ending, to see every result screen
 *     adb shell am start -n io.github.rajivk16.pocketwatch/io.github.rajivk16.pocketwatch.MainActivity --ez fake_offer true --es fake_result Denied
 *     # open a tab
 *     adb shell am start -n io.github.rajivk16.pocketwatch/io.github.rajivk16.pocketwatch.MainActivity --es tab WIDGETS
 */
object DebugHooks {
    /** The address to probe as if discovery had found it, from `offer_host` and `offer_port`. */
    fun offerAddress(intent: Intent?): Pair<String, Int>? {
        val host = intent?.getStringExtra("offer_host") ?: return null
        return host to intent.getIntExtra("offer_port", DEFAULT_PORT)
    }

    /** A made-up laptop to list (`fake_offer`), never paired with for real. */
    fun fakeOffer(intent: Intent?): PairingOffer? =
        if (intent?.getBooleanExtra("fake_offer", false) == true) PairingOffer(FAKE_NAME, FAKE_HOST, DEFAULT_PORT, FAKE_FP, 1, ByteArray(0)) else null

    /**
     * A canned ending for the made-up laptop (`fake_result`; Approved is not offered, it would need a real token).
     * Without one, the made-up pairing shows its code and waits forever.
     */
    fun fakeResult(intent: Intent?): PairingResult? = when (intent?.getStringExtra("fake_result")) {
        "Denied" -> PairingResult.Denied
        "Expired" -> PairingResult.Expired
        "TimedOut" -> PairingResult.TimedOut
        "Mismatch" -> PairingResult.CodeMismatch("4821", "1290")
        "Busy" -> PairingResult.Busy
        "RateLimited" -> PairingResult.RateLimited
        "Unreachable" -> PairingResult.Unreachable
        "Failed" -> PairingResult.Failed(FAKE_STATUS)
        "StoreFailed" -> PairingResult.Failed(PairingFlow.STORE_FAILED)
        "Outdated" -> PairingResult.AgentOutdated(OLD_PROTOCOL)
        else -> null
    }

    /** The tab to open (`tab`: LIVE, WIDGETS, ACTIONS or LAPTOP), for screenshots. */
    fun tab(intent: Intent?): String? = intent?.getStringExtra("tab")

    private const val DEFAULT_PORT = 8765
    private const val FAKE_NAME = "SAMPLE-LAPTOP"
    private const val FAKE_HOST = "192.168.1.20"
    private const val FAKE_FP = "29ff33ae7f8e78e865a2b888b3137b9848daaddadacc7d6651ea4f80649bfc35"
    private const val FAKE_STATUS = 500
    private const val OLD_PROTOCOL = 2
}
