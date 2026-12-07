package io.github.rajivk16.pocketwatch.service

import io.github.rajivk16.pocketwatch.data.LaptopRepository
import io.github.rajivk16.pocketwatch.net.FakeClock
import io.github.rajivk16.pocketwatch.net.Reply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActionRunnerTest {
    private val clock = FakeClock()
    private val agent = FakeAgent()
    private val repo = LaptopRepository({ it() }, clock)
    private val runner = ActionRunner(agent, repo, clock, clock.sleeper)

    @Test fun followsARunToItsEndAndPublishesEachState() {
        val states = ArrayList<String?>()
        repo.addListener { states += it.run?.state }
        agent.startReply = Reply.Ok(FakeAgent.run("running"))
        agent.runReplies = ArrayDeque(listOf(Reply.Ok(FakeAgent.run("running")), Reply.Ok(FakeAgent.run("done"))))
        val last = runner.run("build")
        assertEquals("done", last?.state)
        assertEquals(listOf("running", "running", "done"), states)
        assertEquals(listOf(ActionRunner.FOLLOW_MS, ActionRunner.FOLLOW_MS), clock.sleeps)
    }

    @Test fun aConflictFollowsTheRunAlreadyGoing() {
        agent.startReply = Reply.Failed(409)
        agent.runReplies = ArrayDeque(listOf(Reply.Ok(FakeAgent.run("done"))))
        assertEquals("done", runner.run("build")?.state)
        assertEquals("done", repo.view().run?.state)
    }

    @Test fun nothingStartedMeansNothingPublished() {
        agent.startReply = Reply.Unreachable
        assertNull(runner.run("build"))
        assertNull(repo.view().run)
    }

    @Test fun stopsFollowingAfterTooManyMisses() {
        agent.startReply = Reply.Ok(FakeAgent.run("running"))
        // no run replies queued: every follow poll is unreachable
        val last = runner.run("build")
        assertEquals("running", last?.state)
        assertEquals(ActionRunner.MAX_MISSES, agent.currentRunCalls)
    }

    @Test fun stopsFollowingAtTheDeadline() {
        agent.startReply = Reply.Ok(FakeAgent.run("running"))
        agent.runReplies = ArrayDeque(List(5_000) { Reply.Ok(FakeAgent.run("running")) })
        runner.run("build")
        val polls = (ActionRunner.MAX_FOLLOW_MS / ActionRunner.FOLLOW_MS).toInt()
        assertEquals(polls, agent.currentRunCalls)
    }

    @Test fun cancelPublishesTheLaptopsAnswer() {
        assertEquals("cancelled", runner.cancel()?.state)
        assertEquals("cancelled", repo.view().run?.state)
    }
}
