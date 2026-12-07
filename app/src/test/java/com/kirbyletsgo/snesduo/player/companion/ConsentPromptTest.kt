package com.kirbyletsgo.snesduo.player.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ConsentPromptTest {
    private class Host : ConsentPrompt.Host {
        override var finishing = false
        val shown = mutableListOf<ConsentRequest?>()

        override fun showing(request: ConsentRequest?) {
            shown += request
        }
    }

    private val host = Host()
    private val prompt = ConsentPrompt(host)
    private val answers = mutableListOf<Pair<String, ConsentAnswer>>()

    private fun request(name: String) = ConsentRequest(name, "Game", null, remembered = true) { answers += name to it }

    @Test fun `a question shows and its answer hides it, then reaches the asker once`() {
        prompt.ask(request("a"))
        val shown = prompt.current!!
        assertEquals(listOf(shown), host.shown)
        shown.answer(ConsentAnswer.ALLOW)
        shown.answer(ConsentAnswer.DENY) // a second click on a closing dialog
        assertNull(prompt.current)
        assertEquals(listOf(shown, null), host.shown)
        assertEquals(listOf("a" to ConsentAnswer.ALLOW), answers)
    }

    @Test fun `a second question while one shows is dropped, and the one on screen answers`() {
        prompt.ask(request("a"))
        val first = prompt.current
        prompt.ask(request("b"))
        assertSame(first, prompt.current)
        assertEquals(1, host.shown.size)
        assertEquals(emptyList<Pair<String, ConsentAnswer>>(), answers)
        first!!.answer(ConsentAnswer.NOT_NOW)
        prompt.ask(request("c"))
        assertEquals("c", prompt.current?.packName)
    }

    @Test fun `a finishing player answers not now without showing anything`() {
        host.finishing = true
        prompt.ask(request("a"))
        assertNull(prompt.current)
        assertEquals(emptyList<ConsentRequest?>(), host.shown)
        assertEquals(listOf("a" to ConsentAnswer.NOT_NOW), answers)
    }
}
