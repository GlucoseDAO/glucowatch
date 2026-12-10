package glucowatch.core.watchlink

object WatchLinkBudget {
    /** Native dictionary transports still use compact UTF-8 JSON to measure the logical size. */
    fun fits(text: String, senderMax: Int, receiverMax: Int): Boolean =
        text.toByteArray(Charsets.UTF_8).size <= minOf(senderMax, receiverMax)

    /** Keep the nearest forecast point until the model result has been dropped. */
    fun trim(snapshot: Snapshot, senderMax: Int, receiverMax: Int): Snapshot? {
        fun fits(candidate: Snapshot) = fits(WatchLinkJson.encode(candidate), senderMax, receiverMax)

        var candidate = snapshot
        if (fits(candidate)) return candidate
        val forecast = snapshot.forecast
        if (forecast != null) {
            for (size in forecast.points.lastIndex downTo 1) {
                candidate = candidate.copy(forecast = forecast.copy(points = forecast.points.take(size)))
                if (fits(candidate)) return candidate
            }
        }
        if (candidate.modelResult != null) {
            candidate = candidate.copy(modelResult = null)
            if (fits(candidate)) return candidate
        }
        if (candidate.forecast != null) {
            candidate = candidate.copy(forecast = null)
            if (fits(candidate)) return candidate
        }
        return null
    }
}
