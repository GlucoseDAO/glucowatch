package glucowatch.core

/**
 * What a screen shows of one account's history: a [Main] part, and a [Side] part that is looked up apart and may come later.
 * Each is kept with the owner it was read for. Only what belongs to the owner selected at that moment ([owner]) is given out,
 * so a late answer, a redraw or a tap after a switch never shows the account before it.
 */
class OwnedView<Main : Any, Side : Any>(private val owner: () -> String) {
    private var main: Pair<String, Main>? = null
    private var side: Pair<String, Side>? = null

    /** False when [of] is no longer the selected owner: the value is dropped. */
    fun main(of: String, value: Main): Boolean = (of == owner()).also { if (it) main = of to value }
    fun side(of: String, value: Side): Boolean = (of == owner()).also { if (it) side = of to value }

    /** The main part with its owner's side part, null where that is not read yet; null altogether when nothing of this owner is here. */
    fun now(): Pair<Main, Side?>? {
        val at = owner()
        if (main?.first != at) main = null
        if (side?.first != at) side = null
        return main?.let { it.second to side?.second }
    }

    val lacksSide: Boolean get() { now(); return side == null }
}
