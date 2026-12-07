package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.model.HistorySeries
import io.github.rajivk16.pocketwatch.model.HistorySeries.Bucket
import io.github.rajivk16.pocketwatch.net.Reply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailLoadTest {
    private val day = HistorySeries(60, 6_000, listOf(Bucket(1.0, 2.0, 3.0)))
    private val buffer = listOf(10.0, 20.0, 30.0)

    @Test fun anAnswerIsShown() =
        assertEquals(DetailLoad.Ready(day), DetailLoads.after(DetailLoad.Waiting, Reply.Ok(day), buffer, 9_000))

    @Test fun aLaptopThatStopsAnsweringKeepsTheLastHistoryMarkedStale() {
        val shown = DetailLoad.Ready(day)
        assertEquals(DetailLoad.Ready(day, stale = true), DetailLoads.after(shown, Reply.Unreachable, buffer, 9_000))
        assertEquals(DetailLoad.Ready(day, stale = true), DetailLoads.after(shown, Reply.Failed(500), buffer, 9_000))
    }

    @Test fun noHistoryYetAndNoAnswerSaysSoNotOldAgent() {
        assertEquals(DetailLoad.NotAnswering, DetailLoads.after(DetailLoad.Waiting, Reply.Unreachable, buffer, 9_000))
        assertEquals(DetailLoad.NotAnswering, DetailLoads.after(DetailLoad.Waiting, Reply.Unauthorized, buffer, 9_000))
        assertEquals(DetailLoad.NotAnswering, DetailLoads.after(DetailLoad.Waiting, Reply.CertMismatch, buffer, 9_000))
    }

    @Test fun onlyA404MeansAnOlderAgentAndThePhoneBufferIsDrawn() {
        val l = DetailLoads.after(DetailLoad.Waiting, Reply.Failed(404), buffer, 9_000)
        assertTrue(l is DetailLoad.Ready && l.series.fromPhone && l.series.buckets.size == 3)
    }

    @Test fun anOlderAgentWithNoPhoneBufferSaysWhy() =
        assertEquals(DetailLoad.OldAgent, DetailLoads.after(DetailLoad.Waiting, Reply.Failed(404), emptyList(), 9_000))
}
