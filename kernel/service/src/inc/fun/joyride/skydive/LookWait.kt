package inc.`fun`.joyride.skydive

/** Decides when words that are not on the page may be called missing. That needs a page that was read to its end, shows
 * no turning sign of loading and stood still, however long this phone or this app takes. There is always an end:
 * an advertisement that never stands still costs the time until `last` and not more.
 * No Android and no name of an app in here. Times are in milliseconds and come from the caller. */
internal class LookWait(private val until: Long, private val last: Long, private val looks: Int) {
    enum class Verdict {
        /** Look again. */
        WAIT,
        /** The page is complete and still, and the words are not there. */
        MISSING,
        /** The time is over and the page was still on its way. */
        UNSETTLED,
    }

    private var seen = 0
    private var print: Int? = null
    private var still = 0L
    private var settled = false

    /** One look at the page. `print` changes with what the page shows and is null when nothing could be read.
     * `whole` is false when the time to read ran out before the end of the page. */
    fun look(now: Long, print: Int?, whole: Boolean, loading: Boolean) {
        seen++
        // What was loading often comes a moment after its turning sign is gone, so the page is not still yet then.
        if (print == null || print != this.print || loading) still = now
        this.print = print
        settled = print != null && whole && !loading && seen >= looks && now - still >= STILL_MS
    }

    fun verdict(now: Long) = when {
        now <= until -> Verdict.WAIT
        settled -> Verdict.MISSING
        now > last -> Verdict.UNSETTLED
        else -> Verdict.WAIT
    }

    companion object {
        /** So long nothing may change before a page counts as finished. */
        const val STILL_MS = 1000L
        /** A slow phone manages only a few looks in the time that is enough for others, and its pages come late too. */
        const val LOOKS_AFTER_STEP = 6
        /** The model saw this page before it asked, so one more look is enough. */
        const val LOOKS = 2
    }
}
