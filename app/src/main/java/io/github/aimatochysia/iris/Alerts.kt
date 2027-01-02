package io.github.aimatochysia.iris

/** One arrival of a notification, reduced to what decides whether an effect plays. */
class Post(
    val key: String, val group: String, val pkg: String, val at: Long, val level: Int,
    /** The name of the chat, or the title, then the message, and who wrote it when the app says so. */
    val title: String = "", val text: String = "", val from: String = "",
    val chat: Boolean = false,
    /** The app asked to alert only the first time. */
    val once: Boolean = false,
    /** Stands for its whole group, or belongs to one. [loud] says which of them makes the sound. */
    val summary: Boolean = false, val child: Boolean = false, val loud: Int = ALL,
    /** Do not disturb holds it back. */
    val held: Boolean = false,
    /** When the phone last made a sound or vibrated for it. Android tells this since version 10. */
    val heard: Long = 0,
    /** When its newest chat message was sent, and whether the user wrote that one. */
    val sent: Long = 0, val own: Boolean = false,
    val color: Int = 0, val scene: String? = null,
) {
    internal var news = at
    internal val muted get() = summary && loud == CHILDREN || child && loud == SUMMARY
    internal fun says(o: Post) = title == o.title && text == o.text && sent == o.sent

    companion object { const val ALL = 0; const val SUMMARY = 1; const val CHILDREN = 2 } // the numbers Android uses
}

/** [why] is for the list of recent notifications. Without one there is nothing worth telling. */
enum class Answer(val why: String? = null) {
    PLAY, WAIT, NOTHING,
    SILENT("No effect: a silent notification"), HELD("No effect: Do not disturb is on"),
    UPDATE("No effect: only an update, the phone stayed quiet too"), GROUP("No effect: the app sent it without a sound")
}

/**
 * Plays for the same notifications the phone alerts for. Apps like to post the same notification again for every message, to post a
 * silent message next to a loud summary of all of them, or the other way round, so looking at one post alone is not enough.
 */
class Alerts {
    private val there = LinkedHashMap<String, Post>() // what is in the shade now
    private val played = HashMap<String, Long>() // by group

    /** Remember something that is not news. */
    fun known(p: Post) { there[p.key] = p }
    fun gone(key: String) { there.remove(key) }
    fun forget() = there.clear()

    fun judge(p: Post, least: Int): Answer {
        val old = there.remove(p.key); if (old != null && old.says(p)) p.news = old.news
        there[p.key] = p; if (there.size > MOST) there.remove(there.keys.first())

        val heard = p.heard > (old?.heard ?: 0) && p.at - p.heard < SOON
        // a new message in a chat counts even if the app asked for silence, but what the user wrote never does
        val message = old != null && !p.own && p.sent > old.sent
        val quiet = when {
            heard -> null
            p.muted -> if (p.child && p.news == p.at) Answer.GROUP else Answer.NOTHING // unless its group still speaks up, see [answered]
            old == null || message -> null
            p.own || p.once -> if (p.chat && p.news == p.at && !p.own) Answer.UPDATE else Answer.NOTHING
            old.says(p) && p.at - old.at < AGAIN -> Answer.NOTHING
            else -> null
        }
        return when {
            p.level < least -> if (old == null && !p.muted) Answer.SILENT else Answer.NOTHING
            quiet != null -> quiet
            p.held -> Answer.HELD
            p.at - (played[p.group] ?: 0) < SAME && p.summary -> Answer.NOTHING
            p.summary && p.group.isNotEmpty() -> Answer.WAIT // for the message that it is about
            else -> Answer.PLAY.also { played(p) }
        }
    }

    /** After a [Answer.WAIT]: the message a group's summary was about, or null if that one has already played by itself. */
    fun about(s: Post): Post? {
        if (s.at - (played[s.group] ?: 0) < SAME) return null
        played(s)
        return there.values.filter { it.group == s.group && !it.summary && it.news > s.at - SOON }.maxByOrNull { it.news } ?: s
    }

    /** Whether an effect has played for this post's group since. */
    fun answered(p: Post) = (played[p.group] ?: 0) > p.at - SAME

    private fun played(p: Post) { if (played.size > MOST) played.clear(); played[p.group] = p.at }

    private companion object { const val SOON = 5_000L; const val AGAIN = 3_000L; const val SAME = 1_500L; const val MOST = 300 }
}
