package io.github.aimatochysia.iris

import io.github.aimatochysia.iris.Answer.*
import org.junit.Assert.*
import org.junit.Test

/** What apps really do with their notifications, and whether an effect plays for it. */
class AlertsTest {
    private val a = Alerts(); private var t = 1_000_000L
    private fun post(key: String, text: String = "", group: String = key, after: Long = 60_000, level: Int = 4, once: Boolean = false, summary: Boolean = false, child: Boolean = false, loud: Int = Post.ALL, held: Boolean = false, heard: Boolean = false, sent: Long = 0, own: Boolean = false, chat: Boolean = sent > 0): Post {
        t += after; return Post(key, group, "app", t, level, "Maya", text, "", chat, once, summary, child, loud, held, if (heard) t - 20 else -1, sent, own)
    }
    private fun says(p: Post, least: Int = 3) = a.judge(p, least)

    @Test fun `each new notification plays`() { assertEquals(PLAY, says(post("1", "hi"))); assertEquals(PLAY, says(post("2", "hi", after = 10))) }

    @Test fun `every message plays in an app that keeps one notification per chat`() {
        assertEquals(PLAY, says(post("chat", "one", sent = 1))); assertEquals(PLAY, says(post("chat", "two", sent = 2)))
        // also when it asks Android to alert only once, which is what 0.1.0 missed after the first message
        assertEquals(PLAY, says(post("chat", "three", once = true, sent = 3))); assertEquals(PLAY, says(post("chat", "four", once = true, sent = 4)))
    }

    @Test fun `quiet messages with a loud summary play once, for the newest message`() {
        fun child(key: String, text: String, sent: Int) = post(key, text, "g", after = 5, child = true, loud = Post.SUMMARY, sent = sent.toLong())
        says(child("leo", "old", 1)); t += 60_000
        for (n in 2..4) {
            assertEquals(GROUP, says(child("maya", "message $n", n))); assertEquals(NOTHING, says(child("leo", "old", 1))) // posted again, unchanged
            val s = post("all", "$n messages", "g", after = 5, summary = true, loud = Post.SUMMARY); assertEquals(WAIT, says(s))
            assertEquals("message $n", a.about(s)!!.text); assertNull(a.about(s)); t += 60_000
        }
    }
    @Test fun `the summary may come first`() {
        val s = post("all", "2 messages", "g", summary = true); assertEquals(WAIT, says(s))
        says(post("maya", "hi", "g", after = 100, child = true, loud = Post.SUMMARY, sent = 5)); assertEquals("hi", a.about(s)!!.text)
    }
    @Test fun `a loud message and its summary play once`() {
        assertEquals(PLAY, says(post("mail", "hello", "g", child = true))); assertEquals(NOTHING, says(post("all", "1 new", "g", after = 30, summary = true)))
        val s = post("all", "2 new", "g", summary = true); assertEquals(WAIT, says(s)); assertEquals(PLAY, says(post("mail2", "hello", "g", after = 30, child = true))); assertNull(a.about(s))
    }
    @Test fun `a summary on its own plays`() { val s = post("all", "3 new", "g", summary = true); assertEquals(WAIT, says(s)); assertSame(s, a.about(s)) }
    @Test fun `a summary that leaves the sound to its messages stays quiet`() = assertEquals(NOTHING, says(post("all", "3 new", "g", summary = true, loud = Post.CHILDREN)))
    @Test fun `silent messages stay quiet and say so`() {
        val p = post("m", "hi", "silent", child = true, loud = Post.SUMMARY); assertEquals(GROUP, says(p)); assertFalse(a.answered(p))
        val q = post("n", "hi", "g", child = true, loud = Post.SUMMARY); says(q); val s = post("all", "", "g", after = 5, summary = true); says(s); a.about(s); assertTrue(a.answered(q))
    }

    @Test fun `small updates don't play`() {
        says(post("mail", "3 new")); assertEquals(NOTHING, says(post("mail", "3 new", after = 400))) // the picture was added
        assertEquals(NOTHING, says(post("mail", "2 new", once = true)))
        says(post("chat", "hi", sent = 5)); assertEquals(NOTHING, says(post("chat", "hi", once = true, sent = 5))); assertEquals(UPDATE, says(post("chat", "edited", once = true, sent = 5)))
    }
    @Test fun `an update that alerts again plays`() { says(post("timer", "done")); assertEquals(PLAY, says(post("timer", "done"))) }
    @Test fun `what the user wrote doesn't play`() { says(post("chat", "hi", sent = 5)); assertEquals(NOTHING, says(post("chat", "my answer", sent = 9, own = true))); assertEquals(PLAY, says(post("chat", "and back", sent = 12, once = true))) }
    @Test fun `when the phone made a sound, it plays whatever the app asked for`() {
        says(post("x", "a")); assertEquals(PLAY, says(post("x", "a", after = 500, once = true, heard = true)))
        val p = post("y", "a", heard = true); assertEquals(PLAY, says(p)); t += 500 // the sound of a moment ago isn't a new one
        assertEquals(NOTHING, says(Post("y", "y", "app", t, 4, "Maya", "a", once = true, heard = p.heard)))
    }
    @Test fun `after it was put away, the same notification is new again`() { says(post("chat", "hi", once = true)); a.gone("chat"); assertEquals(PLAY, says(post("chat", "hi", after = 10, once = true))) }
    @Test fun `what was there before Iris started is not news`() { a.known(post("chat", "hi", sent = 1)); assertEquals(NOTHING, says(post("chat", "hi", once = true, sent = 1))); assertEquals(PLAY, says(post("chat", "ho", once = true, sent = 2))) }

    @Test fun `silent notifications and do not disturb`() {
        assertEquals(SILENT, says(post("a", level = 2))); assertEquals(NOTHING, says(post("a", "b", level = 2))); assertEquals(SILENT, says(post("b", level = 3), least = 4)); assertEquals(PLAY, says(post("c", level = 4), least = 4))
        assertEquals(HELD, says(post("d", held = true))); assertEquals(NOTHING, says(post("d", "x", held = true, once = true)))
    }
    @Test fun `it doesn't grow without end`() { repeat(2000) { says(post("k$it", group = "g$it", after = 1)) }; assertEquals(PLAY, says(post("new"))) }
}
