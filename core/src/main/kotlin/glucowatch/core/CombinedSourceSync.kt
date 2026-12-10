package glucowatch.core

/** A source's cache is supplied by the app and must reject writes after its account is changed. */
data class SyncSource(val label: String, val account: SourceAccount, val cache: SyncCache, val problem: String? = null)

data class CombinedData(
    val readings: List<GlucoseReading>,
    val treatments: List<Treatment>,
    val loop: LoopStatus?,
    val therapy: ForecastTherapy = ForecastTherapy(),
)

/** One CGM trajectory with therapy from each selected pump/loop; failure of one does not stop the others. */
class CombinedSourceSync(
    private val transport: HttpTransport = UrlConnectionTransport(),
    private val retainMs: Long = SourceSync.DAY_MS,
    private val includeProfiles: Boolean = false,
) {
    // A local notification source has no remote primary; extras still fetch therapy only.
    fun fetch(primary: SyncSource?, extras: List<SyncSource>, chartHours: Int, now: Long = System.currentTimeMillis()): List<String> =
        failures(primary, extras, chartHours, now).map { (source, message) -> "${source.label}: $message" }

    /** Each source that failed, with why; a source missing here succeeded. */
    fun failures(primary: SyncSource?, extras: List<SyncSource>, chartHours: Int, now: Long = System.currentTimeMillis()): List<Pair<SyncSource, String>> =
        (listOfNotNull(primary?.let { it to true }) + extras.map { it to false }).mapNotNull { (source, glucose) ->
            runCatching {
                source.problem?.let { throw IllegalStateException(it) }
                SourceSync(source.cache, transport, retainMs, includeProfiles).fetch(source.account, chartHours, now, glucose = glucose)
            }.exceptionOrNull()?.let { source to NetworkFailure.describe(it) }
        }

    companion object {
        fun read(primary: SyncCache, extras: List<SyncCache>): CombinedData {
            val sources = listOf(primary) + extras
            return CombinedData(
                readings = CacheFormat.decodeReadings(primary.get(SourceSync.READINGS).orEmpty()),
                treatments = mergeTreatments(sources.map { CacheFormat.decodeTreatments(it.get(SourceSync.TREATMENTS).orEmpty()) }),
                loop = sources.mapNotNull { CacheFormat.decodeLoop(it.get(SourceSync.LOOP).orEmpty()) }
                    .sortedBy { it.timeMillis }.fold(null as LoopStatus?) { older, newer -> newer.mergedOnto(older) },
                therapy = ForecastTherapy.read(sources),
            )
        }
    }
}
