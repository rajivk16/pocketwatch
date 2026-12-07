package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.model.PairingOffer
import io.github.rajivk16.pocketwatch.net.PairingFlow
import io.github.rajivk16.pocketwatch.net.PairingResult

/** Why a pairing attempt ended without a pairing. Each has its own plain message on screen. */
enum class PairFailure(
    /** True when trying again at once has a fair chance (false: wait first, or fix something). */
    val retryNow: Boolean,
) {
    /** Someone pressed No on the laptop. */
    DENIED(true),

    /** The laptop's question timed out (90 s) before anyone answered. */
    EXPIRED(true),

    /** We stopped waiting for an answer. */
    TIMED_OUT(true),

    /** The codes differ: not the laptop it claims to be, or someone in the middle. Nothing was stored. */
    MISMATCH(true),

    /** The laptop is already asking about another phone. */
    BUSY(true),

    /** Too many requests from this phone; the laptop accepts more in a few minutes. */
    RATE_LIMITED(false),

    /** The laptop stopped answering (or answered with another certificate). */
    UNREACHABLE(true),

    /** This phone could not store the pairing safely (the Keystore refused). */
    STORE_FAILED(true),

    /** The laptop runs an agent too old for safe pairing (protocol before v3): update it, then pair. */
    OUTDATED(false),

    /** The laptop answered something this app cannot use. */
    FAILED(true),
}

/** Whether the app may look for laptops on the local network. */
enum class Permission {
    /** Granted, or not needed on this Android version. */
    OK,

    /** Needed and not asked yet: explain first, then ask. */
    NEEDED,

    /** Refused; the person can allow it in settings or pair by QR. */
    DENIED,
}

/** Where a pairing attempt is. */
sealed interface PairPhase {
    /** Looking for laptops and showing what was found. */
    data object Browsing : PairPhase

    /** Request sent to [offer]; waiting for its code. */
    data class Asking(val offer: PairingOffer) : PairPhase

    /**
     * The verified [code] is on screen; waiting for Yes on the laptop. [sinceMs] is when it appeared (the
     * controller's elapsed-time clock), so a screen shown again later still counts down from the right moment.
     */
    data class Confirming(val offer: PairingOffer, val code: String, val sinceMs: Long = 0L) : PairPhase

    /** It ended without a pairing. [ours] and [theirs] are the two codes when they differed. */
    data class Failed(val offer: PairingOffer, val failure: PairFailure, val ours: String? = null, val theirs: String? = null) : PairPhase

    /** Approved and stored. */
    data class Paired(val name: String) : PairPhase
}

/** What the pairing screen shows; derived from [PairingModel.screen]. */
sealed interface PairScreen {
    /** Explain why the app wants to look on the local network, then ask. */
    data object AskPermission : PairScreen

    /** The local network permission was refused. */
    data object PermissionRefused : PairScreen

    /** Not on Wi-Fi: "Join your home Wi-Fi". Recovers by itself. */
    data object OffWifi : PairScreen

    /** Searching; [slow] once nothing turned up for a while (then the fallbacks are offered). */
    data class Looking(val slow: Boolean) : PairScreen

    /** Laptops in view; [selected] is the one Pair would use (null: tap one first). */
    data class Found(val offers: List<PairingOffer>, val selected: PairingOffer?) : PairScreen

    /** See [PairPhase.Asking]. */
    data class Asking(val offer: PairingOffer) : PairScreen

    /** See [PairPhase.Confirming]. */
    data class Confirming(val offer: PairingOffer, val code: String, val sinceMs: Long = 0L) : PairScreen

    /** See [PairPhase.Failed]. */
    data class Failed(val phase: PairPhase.Failed) : PairScreen

    /** See [PairPhase.Paired]. */
    data class Paired(val name: String) : PairScreen
}

/** Something that happened to the pairing screen. */
sealed interface PairEvent {
    /** Wi-Fi came or went. */
    data class Wifi(val on: Boolean) : PairEvent

    /** The local network permission changed. */
    data class Access(val permission: Permission) : PairEvent

    /** The full list of laptops discovery sees right now. */
    data class Offers(val offers: List<PairingOffer>) : PairEvent

    /** A laptop found another way (by address, or a debug build's injector); it joins the list, selected. */
    data class Manual(val offer: PairingOffer) : PairEvent

    /** Nothing found for a while. */
    data object Slow : PairEvent

    /** The person tapped a laptop in the list. */
    data class Select(val fingerprint: String) : PairEvent

    /** The person pressed Pair. */
    data object Pair : PairEvent

    /** The flow verified the code and shows it, at [atMs] on the controller's elapsed-time clock. */
    data class Code(val code: String, val atMs: Long = 0L) : PairEvent

    /**
     * A flow ended. [offer] is the laptop that flow was pairing with (null: the one in the current phase). An
     * [PairingResult.Approved] is never dropped, even from a flow already left behind: its token is stored, so
     * the screen follows what storage says.
     */
    data class Result(val result: PairingResult, val offer: PairingOffer? = null) : PairEvent

    /** Try the same laptop again. */
    data object Retry : PairEvent

    /** Stop (while asking or confirming), or leave a failure for the list. */
    data object Back : PairEvent
}

/** A side effect the controller must carry out after a transition. */
sealed interface PairEffect {
    /** Nothing to do. */
    data object None : PairEffect

    /** Run [PairingFlow] for [offer] on a worker thread. */
    data class Start(val offer: PairingOffer) : PairEffect

    /** Cancel the running flow. */
    data object Cancel : PairEffect

    /** The pairing is stored: leave for the app. */
    data object Done : PairEffect
}

/** The model after an event and what to do about it. */
data class PairStep(val model: PairingModel, val effect: PairEffect = PairEffect.None)

/**
 * The pairing screen's state machine. Pure: the controller feeds it [PairEvent]s and carries out the
 * [PairEffect]s; the view renders [screen]. Discovery keeps running underneath every phase, so a failure can
 * fall back to a fresh list.
 */
data class PairingModel(
    val phase: PairPhase = PairPhase.Browsing,
    val wifi: Boolean = true,
    val permission: Permission = Permission.OK,
    val discovered: List<PairingOffer> = emptyList(),
    val manual: List<PairingOffer> = emptyList(),
    val selected: String? = null,
    val slow: Boolean = false,
) {
    /** Every laptop in view, manual ones first, one per certificate. */
    val offers: List<PairingOffer> get() = (manual + discovered).distinctBy { it.fingerprint }

    /** What to show. */
    fun screen(): PairScreen = when (val p = phase) {
        is PairPhase.Asking -> PairScreen.Asking(p.offer)
        is PairPhase.Confirming -> PairScreen.Confirming(p.offer, p.code, p.sinceMs)
        is PairPhase.Failed -> PairScreen.Failed(p)
        is PairPhase.Paired -> PairScreen.Paired(p.name)
        PairPhase.Browsing -> browsing()
    }

    private fun browsing(): PairScreen {
        val list = offers
        return when {
            list.isNotEmpty() && (manual.isNotEmpty() || (wifi && permission == Permission.OK)) ->
                PairScreen.Found(list, chosen(list))
            permission == Permission.NEEDED -> PairScreen.AskPermission
            permission == Permission.DENIED -> PairScreen.PermissionRefused
            !wifi -> PairScreen.OffWifi
            else -> PairScreen.Looking(slow)
        }
    }

    /** The selected laptop, or the only one when exactly one is in view. */
    private fun chosen(list: List<PairingOffer>): PairingOffer? =
        list.firstOrNull { it.fingerprint == selected } ?: list.singleOrNull()

    /** Applies [event]. */
    fun on(event: PairEvent): PairStep = when (event) {
        is PairEvent.Wifi -> PairStep(copy(wifi = event.on, slow = if (event.on) slow else false))
        is PairEvent.Access -> PairStep(copy(permission = event.permission))
        is PairEvent.Offers -> PairStep(copy(discovered = event.offers, slow = slow && event.offers.isEmpty()))
        is PairEvent.Manual -> PairStep(
            copy(manual = listOf(event.offer) + manual.filter { it.fingerprint != event.offer.fingerprint }, selected = event.offer.fingerprint),
        )
        PairEvent.Slow -> PairStep(if (offers.isEmpty()) copy(slow = true) else this)
        is PairEvent.Select -> PairStep(if (phase == PairPhase.Browsing) copy(selected = event.fingerprint) else this)
        PairEvent.Pair -> pair()
        is PairEvent.Code -> code(event.code, event.atMs)
        is PairEvent.Result -> result(event.result, event.offer)
        PairEvent.Retry -> retry()
        PairEvent.Back -> back()
    }

    private fun pair(): PairStep {
        if (phase != PairPhase.Browsing) return PairStep(this)
        val offer = chosen(offers) ?: return PairStep(this)
        return PairStep(copy(phase = PairPhase.Asking(offer), selected = offer.fingerprint), PairEffect.Start(offer))
    }

    private fun code(code: String, atMs: Long): PairStep {
        val p = phase as? PairPhase.Asking ?: return PairStep(this)
        return PairStep(copy(phase = PairPhase.Confirming(p.offer, code, atMs)))
    }

    private fun result(result: PairingResult, from: PairingOffer?): PairStep {
        val inFlight = when (val p = phase) {
            is PairPhase.Asking -> p.offer
            is PairPhase.Confirming -> p.offer
            else -> null
        }
        if (result is PairingResult.Approved) {
            // Stored already: never drop it, whatever the screen moved on to.
            if (phase is PairPhase.Paired) return PairStep(this)
            val name = (from ?: inFlight)?.name.orEmpty()
            return PairStep(copy(phase = PairPhase.Paired(name)), PairEffect.Done)
        }
        val offer = inFlight ?: return PairStep(this) // a late result of a flow already left behind
        if (from != null && from.fingerprint != offer.fingerprint) return PairStep(this)
        return when (result) {
            PairingResult.Cancelled -> PairStep(copy(phase = PairPhase.Browsing))
            else -> PairStep(copy(phase = failure(offer, result)))
        }
    }

    private fun retry(): PairStep {
        val p = phase as? PairPhase.Failed ?: return PairStep(this)
        return PairStep(copy(phase = PairPhase.Asking(p.offer)), PairEffect.Start(p.offer))
    }

    private fun back(): PairStep = when (phase) {
        is PairPhase.Asking, is PairPhase.Confirming -> PairStep(copy(phase = PairPhase.Browsing), PairEffect.Cancel)
        is PairPhase.Failed -> PairStep(copy(phase = PairPhase.Browsing))
        else -> PairStep(this)
    }

    companion object {
        /** How long a search may come up empty before the fallbacks are offered. */
        const val SLOW_AFTER_MS = 12_000L

        /** How long the "Paired" poster stays before the app opens. */
        const val PAIRED_HOLD_MS = 1_400L

        /**
         * Whether a flow's [result] reaches the model: always for [PairingResult.Approved] (the token is already
         * stored, so the screen must follow storage), otherwise only while that flow is still [current] (not
         * cancelled or replaced).
         */
        fun delivers(result: PairingResult, current: Boolean): Boolean = current || result is PairingResult.Approved

        /** The failure phase for a pairing [result] that is neither approval nor cancellation. */
        fun failure(offer: PairingOffer, result: PairingResult): PairPhase.Failed = when (result) {
            PairingResult.Denied -> PairPhase.Failed(offer, PairFailure.DENIED)
            PairingResult.Expired -> PairPhase.Failed(offer, PairFailure.EXPIRED)
            PairingResult.TimedOut -> PairPhase.Failed(offer, PairFailure.TIMED_OUT)
            is PairingResult.CodeMismatch -> PairPhase.Failed(offer, PairFailure.MISMATCH, result.ours, result.theirs)
            PairingResult.Busy -> PairPhase.Failed(offer, PairFailure.BUSY)
            PairingResult.RateLimited -> PairPhase.Failed(offer, PairFailure.RATE_LIMITED)
            PairingResult.Unreachable -> PairPhase.Failed(offer, PairFailure.UNREACHABLE)
            is PairingResult.AgentOutdated -> PairPhase.Failed(offer, PairFailure.OUTDATED)
            is PairingResult.Failed ->
                PairPhase.Failed(offer, if (result.status == PairingFlow.STORE_FAILED) PairFailure.STORE_FAILED else PairFailure.FAILED)
            // Not failures; mapped here only so the when is exhaustive.
            is PairingResult.Approved, PairingResult.Cancelled -> PairPhase.Failed(offer, PairFailure.FAILED)
        }
    }
}
