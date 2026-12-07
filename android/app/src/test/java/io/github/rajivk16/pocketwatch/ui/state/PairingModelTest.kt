package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.model.PairingOffer
import io.github.rajivk16.pocketwatch.net.PairingFlow
import io.github.rajivk16.pocketwatch.net.PairingResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingModelTest {
    private val a = offer("LAPTOP-A", "a")
    private val b = offer("LAPTOP-B", "b")

    private fun offer(name: String, fpChar: String) = PairingOffer(name, "192.168.1.20", 8765, fpChar.repeat(64), 0, ByteArray(0))

    /** Applies [events] in order from [start] and returns the last step. */
    private fun run(start: PairingModel, vararg events: PairEvent): PairStep {
        var step = PairStep(start)
        for (e in events) step = step.model.on(e)
        return step
    }

    private fun asking(offer: PairingOffer = a) = run(PairingModel(), PairEvent.Offers(listOf(offer)), PairEvent.Pair).model

    @Test fun startsLookingAndSlowsDown() {
        assertEquals(PairScreen.Looking(slow = false), PairingModel().screen())
        assertEquals(PairScreen.Looking(slow = true), PairingModel().on(PairEvent.Slow).model.screen())
    }

    @Test fun slowIgnoredOnceSomethingIsFound() {
        val m = run(PairingModel(), PairEvent.Offers(listOf(a)), PairEvent.Slow).model
        assertFalse(m.slow)
    }

    @Test fun offersClearSlow() {
        val m = run(PairingModel(), PairEvent.Slow, PairEvent.Offers(listOf(a))).model
        assertFalse(m.slow)
        assertEquals(PairScreen.Found(listOf(a), a), m.screen())
    }

    @Test fun oneLaptopIsPreselectedButStillNeedsTheTap() {
        val step = PairingModel().on(PairEvent.Offers(listOf(a)))
        assertEquals(PairEffect.None, step.effect)
        assertEquals(PairScreen.Found(listOf(a), a), step.model.screen())
    }

    @Test fun manyLaptopsNeedAChoiceBeforePair() {
        val m = PairingModel().on(PairEvent.Offers(listOf(a, b))).model
        assertEquals(PairScreen.Found(listOf(a, b), null), m.screen())
        val noChoice = m.on(PairEvent.Pair)
        assertEquals(PairEffect.None, noChoice.effect)
        val chosen = run(m, PairEvent.Select(b.fingerprint), PairEvent.Pair)
        assertEquals(PairEffect.Start(b), chosen.effect)
        assertEquals(PairScreen.Asking(b), chosen.model.screen())
    }

    @Test fun offWifiAndPermissionScreens() {
        assertEquals(PairScreen.OffWifi, PairingModel().on(PairEvent.Wifi(false)).model.screen())
        assertEquals(PairScreen.AskPermission, PairingModel().on(PairEvent.Access(Permission.NEEDED)).model.screen())
        assertEquals(PairScreen.PermissionRefused, PairingModel().on(PairEvent.Access(Permission.DENIED)).model.screen())
    }

    @Test fun wifiReturningRecoversByItself() {
        val m = run(PairingModel(), PairEvent.Wifi(false), PairEvent.Wifi(true), PairEvent.Offers(listOf(a))).model
        assertEquals(PairScreen.Found(listOf(a), a), m.screen())
    }

    @Test fun discoveredOffersHiddenOffWifiButManualOnesStay() {
        val off = run(PairingModel(), PairEvent.Offers(listOf(a)), PairEvent.Wifi(false)).model
        assertEquals(PairScreen.OffWifi, off.screen())
        val manual = off.on(PairEvent.Manual(b)).model
        assertEquals(PairScreen.Found(listOf(b, a), b), manual.screen())
    }

    @Test fun manualOfferJoinsFirstAndSelected() {
        val m = run(PairingModel(), PairEvent.Offers(listOf(a)), PairEvent.Manual(b)).model
        val s = m.screen() as PairScreen.Found
        assertEquals(listOf(b, a), s.offers)
        assertEquals(b, s.selected)
    }

    @Test fun sameCertificateListedOnce() {
        val again = PairingOffer("LAPTOP-A", "10.0.2.2", 8771, a.fingerprint, 0, ByteArray(0))
        val m = run(PairingModel(), PairEvent.Offers(listOf(a)), PairEvent.Manual(again)).model
        assertEquals(1, m.offers.size)
    }

    @Test fun codeThenApproval() {
        val withCode = asking().on(PairEvent.Code("4821")).model
        assertEquals(PairScreen.Confirming(a, "4821"), withCode.screen())
        val done = withCode.on(PairEvent.Result(PairingResult.Approved("dev1")))
        assertEquals(PairScreen.Paired("LAPTOP-A"), done.model.screen())
        assertEquals(PairEffect.Done, done.effect)
    }

    @Test fun codeOutsideAskingIgnored() {
        assertEquals(PairingModel(), PairingModel().on(PairEvent.Code("1234")).model)
    }

    @Test fun everyFailureMapsToItsOwnMessage() {
        val cases = mapOf(
            PairingResult.Denied to PairFailure.DENIED,
            PairingResult.Expired to PairFailure.EXPIRED,
            PairingResult.TimedOut to PairFailure.TIMED_OUT,
            PairingResult.CodeMismatch("4821", "1290") to PairFailure.MISMATCH,
            PairingResult.Busy to PairFailure.BUSY,
            PairingResult.RateLimited to PairFailure.RATE_LIMITED,
            PairingResult.Unreachable to PairFailure.UNREACHABLE,
            PairingResult.Failed(500) to PairFailure.FAILED,
            PairingResult.Failed(PairingFlow.STORE_FAILED) to PairFailure.STORE_FAILED,
            PairingResult.AgentOutdated(2) to PairFailure.OUTDATED,
        )
        for ((result, failure) in cases) {
            for (from in listOf(asking(), asking().on(PairEvent.Code("4821")).model)) {
                val step = from.on(PairEvent.Result(result))
                val screen = step.model.screen() as PairScreen.Failed
                assertEquals("$result", failure, screen.phase.failure)
                assertEquals(a, screen.phase.offer)
                assertEquals(PairEffect.None, step.effect)
            }
        }
        assertEquals(PairFailure.entries.toSet(), cases.values.toSet())
    }

    @Test fun mismatchKeepsBothCodes() {
        val p = (asking().on(PairEvent.Result(PairingResult.CodeMismatch("4821", "1290"))).model.phase as PairPhase.Failed)
        assertEquals("4821", p.ours)
        assertEquals("1290", p.theirs)
    }

    @Test fun cancelledGoesBackToTheList() {
        val m = asking().on(PairEvent.Result(PairingResult.Cancelled)).model
        assertEquals(PairPhase.Browsing, m.phase)
        assertEquals(PairScreen.Found(listOf(a), a), m.screen())
    }

    @Test fun lateResultsAreIgnored() {
        val browsing = PairingModel().on(PairEvent.Offers(listOf(a))).model
        assertEquals(browsing, browsing.on(PairEvent.Result(PairingResult.Denied)).model)
        assertEquals(browsing, browsing.on(PairEvent.Result(PairingResult.Cancelled, a)).model)
        val failed = asking().on(PairEvent.Result(PairingResult.Busy)).model
        assertEquals(failed, failed.on(PairEvent.Result(PairingResult.Denied)).model)
        // a failure of another laptop's (replaced) flow does not end this one
        val askingB = asking(b)
        assertEquals(askingB, askingB.on(PairEvent.Result(PairingResult.Denied, a)).model)
    }

    @Test fun anApprovalIsNeverDroppedBecauseTheTokenIsStored() {
        // Back pressed just after the flow stored the token: the screen follows storage, not the button.
        val backed = asking().on(PairEvent.Code("4821")).model.on(PairEvent.Back).model
        assertEquals(PairPhase.Browsing, backed.phase)
        val late = backed.on(PairEvent.Result(PairingResult.Approved("dev1"), a))
        assertEquals(PairScreen.Paired("LAPTOP-A"), late.model.screen())
        assertEquals(PairEffect.Done, late.effect)
        // from a failure screen, or while another laptop is being asked, too
        val failed = asking().on(PairEvent.Result(PairingResult.Busy)).model
        assertEquals(PairEffect.Done, failed.on(PairEvent.Result(PairingResult.Approved("x"), a)).effect)
        val other = asking(b).on(PairEvent.Result(PairingResult.Approved("x"), a))
        assertEquals(PairScreen.Paired("LAPTOP-A"), other.model.screen())
        // and only once
        assertEquals(PairStep(late.model), late.model.on(PairEvent.Result(PairingResult.Approved("dev1"), a)))
    }

    @Test fun whichResultsReachTheModel() {
        assertTrue(PairingModel.delivers(PairingResult.Denied, current = true))
        assertFalse(PairingModel.delivers(PairingResult.Denied, current = false))
        assertFalse(PairingModel.delivers(PairingResult.Cancelled, current = false))
        assertTrue(PairingModel.delivers(PairingResult.Approved("d"), current = false))
        assertTrue(PairingModel.delivers(PairingResult.Approved("d"), current = true))
    }

    @Test fun theCodeKeepsWhenItAppearedSoAReturningScreenCountsDownCorrectly() {
        val m = asking().on(PairEvent.Code("4821", atMs = 5_000L)).model
        assertEquals(PairScreen.Confirming(a, "4821", 5_000L), m.screen())
        // unrelated events while the app was in the background change nothing about it
        val later = run(m, PairEvent.Wifi(true), PairEvent.Offers(emptyList()), PairEvent.Slow).model
        assertEquals(PairScreen.Confirming(a, "4821", 5_000L), later.screen())
    }

    @Test fun aFreshBrowseForgetsLaptopsSeenBeforeAPause() {
        val found = PairingModel().on(PairEvent.Offers(listOf(a, b))).model
        val fresh = found.on(PairEvent.Offers(emptyList())).model // what the controller sends when browsing restarts
        assertEquals(PairScreen.Looking(slow = false), fresh.screen())
        val manual = run(PairingModel(), PairEvent.Offers(listOf(a)), PairEvent.Manual(b), PairEvent.Offers(emptyList())).model
        assertEquals(PairScreen.Found(listOf(b), b), manual.screen()) // a laptop added by address stays
    }

    @Test fun retryStartsTheSameLaptopAgain() {
        val failed = asking().on(PairEvent.Result(PairingResult.Denied)).model
        val step = failed.on(PairEvent.Retry)
        assertEquals(PairEffect.Start(a), step.effect)
        assertEquals(PairScreen.Asking(a), step.model.screen())
    }

    @Test fun retryOnlyFromFailure() {
        assertEquals(PairEffect.None, asking().on(PairEvent.Retry).effect)
    }

    @Test fun backCancelsAFlowInProgress() {
        val step = asking().on(PairEvent.Back)
        assertEquals(PairEffect.Cancel, step.effect)
        assertEquals(PairPhase.Browsing, step.model.phase)
        val confirming = asking().on(PairEvent.Code("4821")).model.on(PairEvent.Back)
        assertEquals(PairEffect.Cancel, confirming.effect)
    }

    @Test fun backLeavesAFailureWithoutCancelling() {
        val step = asking().on(PairEvent.Result(PairingResult.Expired)).model.on(PairEvent.Back)
        assertEquals(PairEffect.None, step.effect)
        assertEquals(PairPhase.Browsing, step.model.phase)
    }

    @Test fun selectionIgnoredWhilePairing() {
        val m = asking()
        assertEquals(m, m.on(PairEvent.Select(b.fingerprint)).model)
    }

    @Test fun pairWhilePairingDoesNothing() {
        assertEquals(PairEffect.None, asking().on(PairEvent.Pair).effect)
    }

    @Test fun retryNowFlags() {
        assertFalse(PairFailure.RATE_LIMITED.retryNow)
        assertFalse(PairFailure.OUTDATED.retryNow)
        assertTrue(PairFailure.DENIED.retryNow)
        assertTrue(PairFailure.MISMATCH.retryNow)
    }

    @Test fun failureHelperCoversNonFailuresSafely() {
        assertEquals(PairFailure.FAILED, PairingModel.failure(a, PairingResult.Cancelled).failure)
        assertNull(PairingModel.failure(a, PairingResult.Denied).ours)
    }
}
