package io.github.rajivk16.pocketwatch.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionsParserTest {
    @Test fun parsesActionsAndDropsBadIds() {
        val list = ActionsParser.actions(
            """{"actions":[
              |{"id":"build","label":"Build","desc":"Runs the build","kind":"builtin","minutes":3},
              |{"id":"review-ai","label":"Review","model":"sonnet","minutes":500},
              |{"id":"../etc","label":"Evil"},{"id":"UPPER"},{"label":"no id"},7]}""".trimMargin()
        )
        assertEquals(listOf("build", "review-ai"), list.map { it.id })
        assertNull(list[0].model)
        assertEquals("sonnet", list[1].model)
        assertEquals(60, list[1].minutes)
        assertEquals("builtin", list[1].kind)
    }

    @Test fun capsTheList() {
        val many = (1..40).joinToString(",", "{\"actions\":[", "]}") { """{"id":"a$it"}""" }
        assertEquals(ActionsParser.MAX_ACTIONS, ActionsParser.actions(many).size)
    }

    @Test fun unusableBodiesGiveEmptyLists() {
        for (b in listOf("", "{}", "[]", "{\"actions\":{}}", "garbage")) assertTrue(ActionsParser.actions(b).isEmpty())
    }

    @Test fun parsesARunAndKeepsTheNewestOutput() {
        val out = "x".repeat(5000) + "\\nlast line" // JSON-escaped newline
        val r = requireNotNull(ActionsParser.run("""{"run":{"id":"r1","action":"build","label":"Build","state":"running","output":"$out\u0007","summary":""}}"""))
        assertTrue(r.running)
        assertFalse(r.failed)
        assertEquals(ActionsParser.MAX_OUTPUT - 1, r.output.length) // the bell is stripped after the cut
        assertTrue(r.output.endsWith("\nlast line"))
    }

    @Test fun runStates() {
        for (state in listOf("failed", "timeout", "cancelled")) {
            val r = requireNotNull(ActionsParser.run("""{"run":{"state":"$state"}}"""))
            assertTrue(r.failed)
            assertFalse(r.running)
        }
        assertNull(ActionsParser.run("{}"))
        assertNull(ActionsParser.run("{\"run\":[]}"))
    }

    @Test fun availabilityDefaultsToTrueForOlderAgents() {
        val acts = ActionsParser.actions("""{"actions":[{"id":"a","kind":"claude","available":false},{"id":"b","kind":"builtin"}]}""")
        assertFalse(acts[0].available)
        assertTrue(acts[1].available)
    }
}
