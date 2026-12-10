package glucowatch.core.watchlink

import glucowatch.core.GlucoseHistory.FRESH_MS

private const val CLOCK_SKEW_MS = 120_000L

/**
 * One pairing's receiver state. Persist it as a unit so the reading, send order, and alarm history
 * survive a restart together. Start with an empty state for a different phone pairing.
 */
data class WatchState(
    val snapshot: Snapshot? = null,
    val pendingAcks: List<AlarmAck> = emptyList(),
    val promptedAlarmIds: Set<String> = emptySet(),
    val acknowledgedAlarmIds: Set<String> = emptySet(),
) {
    val reading: Reading? get() = snapshot?.reading
    val settings: Settings get() = snapshot?.settings ?: Settings()

    fun isFuture(nowMs: Long): Boolean = reading?.let { it.tMs > nowMs } ?: false

    fun shownReading(nowMs: Long): Reading? = reading?.takeIf { it.tMs <= nowMs }

    /** Hidden and absent readings have no display age. */
    fun ageMinutes(nowMs: Long): Long? = shownReading(nowMs)?.let { (nowMs - it.tMs) / MINUTE_MS }

    fun isStale(nowMs: Long): Boolean = shownReading(nowMs)?.let { nowMs - it.tMs > FRESH_MS } ?: false

    fun visibleForecast(nowMs: Long): Forecast? {
        val base = shownReading(nowMs) ?: return null
        val forecast = snapshot?.forecast ?: return null
        if (isStale(nowMs) || forecast.baseMs != base.tMs) return null
        val futurePoints = forecast.points.filter { it.tMs > nowMs }
        return forecast.copy(points = futurePoints).takeIf { futurePoints.isNotEmpty() }
    }

    fun currentAlarm(nowMs: Long): Alarm? {
        val current = snapshot ?: return null
        val alarm = current.alarm ?: return null
        val base = shownReading(nowMs) ?: return null
        if (current.sourceState != SourceState.OK || isStale(nowMs) || alarm.baseMs != base.tMs) return null
        if (alarm.tMs > nowMs || nowMs - alarm.tMs > FRESH_MS) return null
        return if (alarm.id in acknowledgedAlarmIds) alarm.copy(acknowledged = true) else alarm
    }

    /** An interactive surface consumes a prompt once, even if the phone sends that alarm again. */
    fun takeAlarmPrompt(nowMs: Long): Pair<WatchState, Alarm?> {
        val alarm = currentAlarm(nowMs)
        if (alarm == null || alarm.acknowledged || alarm.id in promptedAlarmIds) return this to null
        return copy(promptedAlarmIds = promptedAlarmIds + alarm.id) to alarm
    }

    /** Queue the alarm the user acted on and keep it silent while the phone confirms the action. */
    fun acknowledgeAlarm(alarmId: String, nowMs: Long, alarmAckSupported: Boolean): WatchState {
        val current = snapshot ?: return this
        val alarm = currentAlarm(nowMs) ?: return this
        if (!alarmAckSupported || alarm.id != alarmId || alarm.acknowledged || nowMs !in 1..MAX_TIME_MS) return this
        return copy(
            pendingAcks = pendingAcks + AlarmAck(current.source, alarm.id, nowMs),
            acknowledgedAlarmIds = acknowledgedAlarmIds + alarm.id,
        )
    }

    companion object {
        /** Apply a schema-valid snapshot only after its ordering and clock checks pass. */
        fun apply(state: WatchState, snapshot: Snapshot, nowMs: Long): WatchState {
            val previous = state.snapshot
            if (previous != null && snapshot.sentMs <= previous.sentMs) return state
            if (listOfNotNull(snapshot.sentMs, snapshot.reading?.tMs, snapshot.alarm?.tMs)
                    .any { nowMs < it - CLOCK_SKEW_MS }
            ) return state

            val sameSource = previous?.source == snapshot.source
            val oldReading = previous?.reading
            val newReading = snapshot.reading
            if (sameSource && oldReading != null && newReading != null && newReading.tMs < oldReading.tMs) return state

            val accepted = if (sameSource && newReading == null) {
                snapshot.copy(reading = oldReading, forecast = null, alarm = null)
            } else {
                snapshot
            }
            val confirmed = snapshot.ackIds.orEmpty()
            val phoneAcknowledged = accepted.alarm?.takeIf { it.acknowledged }?.id
            return state.copy(
                snapshot = accepted,
                pendingAcks = state.pendingAcks.filterNot { it.alarmId in confirmed },
                acknowledgedAlarmIds = state.acknowledgedAlarmIds + confirmed + listOfNotNull(phoneAcknowledged),
            )
        }
    }
}
