package glucowatch.core

/** An error as its kinds and places in the code. Its message is left out: it can hold a reading, an address or a login. */
object CrashText {
    private const val FRAMES = 40
    fun of(error: Throwable): String {
        val seen = ArrayList<Throwable>()
        var at: Throwable? = error
        while (at != null && seen.size < 5 && seen.none { it === at }) { seen += at; at = at.cause }
        return seen.withIndex().joinToString("\n") { (i, e) ->
            val frames = e.stackTrace
            (if (i == 0) "" else "Caused by: ") + e.javaClass.name + frames.take(FRAMES).joinToString("") { "\n  at $it" } +
                if (frames.size > FRAMES) "\n  … ${frames.size - FRAMES} more" else ""
        }
    }
}
