package glucowatch.core

/**
 * Where Home's list of meals and insulin stands for the hours the chart shows (D46, Livia: "at default it shows the
 * latest- when i scroll the graph to earlier hours it just scrolls to match the content").
 */
object LogFollow {
    /**
     * The row to put at the top of a list whose [times] run newest first. Following now ([live]) that is the latest
     * entry, whenever it was; with the chart moved back it is the newest entry inside [window]. Null when there is
     * nothing to show: an empty list, or hours in which nothing was logged.
     */
    fun top(times: List<Long>, window: LongRange, live: Boolean): Int? =
        if (live) times.indices.firstOrNull() else times.indexOfFirst { it in window }.takeIf { it >= 0 }
}
