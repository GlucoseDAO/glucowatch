package glucowatch.core.link

import glucowatch.core.CacheFormat
import glucowatch.core.CombinedSourceSync
import glucowatch.core.DemoData
import glucowatch.core.GlucoseReading
import glucowatch.core.InsulinKind
import glucowatch.core.LoopStatus
import glucowatch.core.SourceSync
import glucowatch.core.SyncCache
import glucowatch.core.Treatment
import glucowatch.core.Trend
import glucowatch.core.LinearTrendPredictor
import glucowatch.core.NightscoutApi
import glucowatch.core.Region
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhoneLinkTest {
    private val watchId = LinkCrypto.randomBytes(PhoneLink.ID_BYTES)
    private val now = 1_745_000_000_000L

    private class FakePhone(var open: Boolean = true) : PhoneLinkHandler {
        override val phoneId = LinkCrypto.randomBytes(PhoneLink.ID_BYTES)
        override val phoneName = "Test phone"
        val keys = mutableMapOf<String, ByteArray>()
        var offered: PairingKeys? = null
        var horizon = -1
        var relay: LinkSnapshot? = null
        var syncs = 0
        override fun synced() { syncs++ }

        override fun pairingOpen() = open

        override fun offerPairing(watchId: ByteArray, keys: PairingKeys) {
            offered = keys
            this.keys[watchId.contentToString()] = keys.key
        }

        override fun keyFor(watchId: ByteArray) = keys[watchId.contentToString()]

        override fun snapshot(horizonMinutes: Int): LinkSnapshot {
            horizon = horizonMinutes
            relay?.let { return it }
            val readings = DemoData.readings(1_745_000_000_000L)
            return LinkSnapshot(
                upstream = "demo",
                sourceLabel = "Demo data",
                readings = readings,
                treatments = DemoData.treatments(1_745_000_000_000L),
                loop = DemoData.loopStatus(1_745_000_000_000L),
                forecast = LinearTrendPredictor().predict(readings, horizonMinutes),
            )
        }

        override fun account() = LinkAccount(LinkSource.NIGHTSCOUT, nightscoutUrl = "https://ns.example", nightscoutToken = "tok-ен", nightscoutApi = NightscoutApi.V3)
    }

    /** Runs [watch] against [PhoneLinkServer] over a pair of in-memory pipes, like one RFCOMM connection. */
    private fun <T> connect(phone: PhoneLinkHandler, watch: (InputStream, OutputStream) -> T): T {
        val toPhone = PipedOutputStream()
        val phoneIn = PipedInputStream(toPhone, 1 shl 16)
        val toWatch = PipedOutputStream()
        val watchIn = PipedInputStream(toWatch, 1 shl 16)
        val server = thread { PhoneLinkServer.serve(phoneIn, toWatch, phone); toWatch.close() }
        try {
            return watch(watchIn, toPhone)
        } finally {
            toPhone.close()
            server.join(5_000)
        }
    }

    private fun paired(phone: FakePhone): ByteArray {
        val offer = connect(phone) { i, o -> WatchLinkClient(watchId).pair(i, o) }
        return offer.keys.key
    }

    @Test
    fun `pairing gives both sides the same key and code`() {
        val phone = FakePhone()
        val offer = connect(phone) { i, o -> WatchLinkClient(watchId).pair(i, o) }
        val phoneSide = assertNotNull(phone.offered)
        assertContentEquals(phoneSide.key, offer.keys.key)
        assertEquals(phoneSide.code, offer.keys.code)
        assertTrue(offer.keys.code.matches(Regex("\\d{6}")))
        assertEquals(7, offer.keys.displayCode.length)
        assertContentEquals(phone.phoneId, offer.phoneId)
        assertEquals("Test phone", offer.phoneName)
    }

    @Test
    fun `a phone that is not pairing turns the watch away`() {
        val phone = FakePhone(open = false)
        val e = assertFailsWith<LinkException> { connect(phone) { i, o -> WatchLinkClient(watchId).pair(i, o) } }
        assertTrue(PhoneLink.PHONE_PAIR_PATH in e.message!!, e.message)
        assertNull(phone.offered)
    }

    @Test
    fun `watch-started search completes the handshake when phone pairing opens later`() {
        val phone = FakePhone(open = false)
        var time = 0L
        var refusals = 0
        val search = PairingSearch({ time }) { time += it; phone.open = true }
        val offer = search.await(onRetry = { refusals++ }) {
            connect(phone) { input, output -> WatchLinkClient(watchId).pair(input, output) }
        }
        assertEquals(1, refusals)
        assertEquals(offer.keys.code, assertNotNull(phone.offered).code)
        assertContentEquals(offer.keys.key, phone.offered!!.key)
    }

    @Test
    fun `sync relays the phone's day and forecast`() {
        val phone = FakePhone()
        val key = paired(phone)
        val snapshot = connect(phone) { i, o -> WatchLinkClient(watchId).sync(i, o, key, horizonMinutes = 30) }
        assertEquals(30, phone.horizon)
        assertEquals(DemoData.readings(now), snapshot.readings)
        assertEquals(DemoData.treatments(now), snapshot.treatments)
        assertEquals(DemoData.loopStatus(now), snapshot.loop)
        assertEquals(LinearTrendPredictor.ID, snapshot.forecast?.modelId)
        assertEquals(6, snapshot.forecast?.points?.size)
        assertEquals("Demo data", snapshot.sourceLabel)
        assertNull(snapshot.error)
        assertEquals(1, phone.syncs)
    }

    @Test
    fun `a sync counts only once its answer was written`() {
        val phone = FakePhone()
        val key = paired(phone)
        // The answer cannot be written: the watch's side is gone.
        val closed = object : OutputStream() { override fun write(b: Int) = throw java.io.IOException("Broken pipe") }
        val request = PipedOutputStream()
        val phoneIn = PipedInputStream(request, 1 shl 16)
        val watch = thread { runCatching { WatchLinkClient(watchId).sync(PipedInputStream(PipedOutputStream()), request, key, 0) } }
        PhoneLinkServer.serve(phoneIn, closed, phone)
        request.close(); watch.join(2_000)
        assertEquals(0, phone.syncs)
        // Neither a wrong key nor an account request counts as a sync.
        runCatching { connect(phone) { i, o -> WatchLinkClient(watchId).sync(i, o, LinkCrypto.randomBytes(32), 0) } }
        connect(phone) { i, o -> WatchLinkClient(watchId).account(i, o, key) }
        assertEquals(0, phone.syncs)
    }

    private class MemoryCache : SyncCache {
        val values = mutableMapOf<String, String>()
        override fun get(key: String) = values[key]
        override fun put(values: Map<String, String?>) {
            values.forEach { (k, v) -> if (v == null) this.values.remove(k) else this.values[k] = v }
        }
    }

    @Test
    fun `sync relays glucose from the primary source and pump therapy from the secondary`() {
        val dexcom = MemoryCache()
        val carelink = MemoryCache()
        val readings = listOf(GlucoseReading(now - 300_000L, 118, Trend.Flat), GlucoseReading(now, 121, Trend.FortyFiveUp))
        val bolus = Treatment(now - 3_600_000L, insulin = 3.5, carbs = 40.0)
        val auto = Treatment(now - 1_800_000L, insulin = 0.2, automatic = true)
        val basal = Treatment(now - 900_000L, insulinKind = InsulinKind.BASAL, basalRate = 0.65, durationMinutes = 30.0)
        val percentTemp = Treatment(now - 300_000L, insulinKind = InsulinKind.BASAL,
            basalPercent = 130.0, durationMinutes = 60.0, percentOfProfile = true)
        dexcom.put(mapOf(SourceSync.READINGS to CacheFormat.encodeReadings(readings)))
        // The pump's own sensor values never reach the chart; its insulin and IOB do.
        carelink.put(mapOf(
            SourceSync.READINGS to CacheFormat.encodeReadings(listOf(GlucoseReading(now, 240, Trend.Flat))),
            SourceSync.TREATMENTS to CacheFormat.encodeTreatments(listOf(bolus, auto, basal, percentTemp)),
            SourceSync.LOOP to CacheFormat.encodeLoop(LoopStatus(now - 60_000L, iob = 2.4)),
        ))
        val combined = CombinedSourceSync.read(dexcom, listOf(carelink))
        val phone = FakePhone()
        phone.relay = LinkSnapshot("dexcom+carelink", "Dexcom Share + CareLink (MiniMed) insulin",
            combined.readings, combined.treatments, combined.loop)
        val key = paired(phone)

        val snapshot = connect(phone) { i, o -> WatchLinkClient(watchId).sync(i, o, key, horizonMinutes = 0) }
        assertEquals(readings, snapshot.readings)
        assertEquals(listOf(bolus, auto, basal, percentTemp), snapshot.treatments)
        assertEquals(0.65, snapshot.treatments.single { it.basalRate != null }.basalRate)
        assertEquals("130%", snapshot.treatments.single { it.percentOfProfile }.basalValue())
        assertEquals(2.4, snapshot.loop?.iob)
        assertEquals("Dexcom Share + CareLink (MiniMed) insulin", snapshot.sourceLabel)
    }

    @Test
    fun `account copies the phone's login`() {
        val phone = FakePhone()
        val key = paired(phone)
        val account = connect(phone) { i, o -> WatchLinkClient(watchId).account(i, o, key) }
        assertEquals(phone.account(), account)
        assertEquals(Region.OUS, account.region)
    }

    @Test
    fun `an unknown watch or a wrong key gets nothing`() {
        val phone = FakePhone()
        val stranger = assertFailsWith<LinkException> {
            connect(phone) { i, o -> WatchLinkClient(watchId).sync(i, o, LinkCrypto.randomBytes(32), 0) }
        }
        assertTrue("Pair them again" in stranger.message!!)

        paired(phone)
        val wrongKey = assertFailsWith<LinkException> {
            connect(phone) { i, o -> WatchLinkClient(watchId).sync(i, o, LinkCrypto.randomBytes(32), 0) }
        }
        assertTrue("no longer matches" in wrongKey.message!!)
    }

    @Test
    fun `sealed messages reject tampering and another direction`() {
        val key = LinkCrypto.randomBytes(32)
        val sealed = LinkCrypto.seal(key, byteArrayOf(1), "hello".toByteArray())
        assertEquals("hello", String(LinkCrypto.open(key, byteArrayOf(1), sealed)))
        assertFailsWith<LinkException> { LinkCrypto.open(key, byteArrayOf(2), sealed) }
        sealed[sealed.size - 1] = (sealed.last() + 1).toByte()
        assertFailsWith<LinkException> { LinkCrypto.open(key, byteArrayOf(1), sealed) }
    }

    @Test
    fun `old protocol gets an update message instead of losing basal data silently`() {
        for (version in listOf(1, 2)) {
            val error = assertFailsWith<LinkException> {
                connect(FakePhone()) { i, o ->
                    val link = Frames(i, o)
                    link.send(message { writeInt(version); writeByte(PhoneLink.SYNC); write(watchId) })
                    link.receiveOk()
                }
            }
            assertTrue("Update both" in error.message!!)
        }
    }

    @Test
    fun `a watch that reveals another key than it committed to is refused`() {
        val phone = FakePhone()
        val committed = PairingKeyPair.generate()
        val revealed = PairingKeyPair.generate()
        val e = assertFailsWith<LinkException> {
            connect(phone) { i, o ->
                val link = Frames(i, o)
                link.send(message { writeInt(PhoneLink.VERSION); writeByte(PhoneLink.PAIR); write(watchId); writeBlob(committed.commitment) })
                link.receiveOk()
                link.send(message { writeBlob(revealed.publicKey) })
                link.receiveOk()
            }
        }
        assertTrue("does not match" in e.message!!)
        assertNull(phone.offered)
    }

    private class FilePhone(val bytes: ByteArray) : PhoneLinkHandler by FakePhone() {
        val phone = FakePhone()
        var seen: Map<String, Long>? = null
        val file = LinkFile("io.example.watch", 32, bytes.size.toLong(), LinkCrypto.sha256(bytes))
        override fun keyFor(watchId: ByteArray) = phone.keyFor(watchId)
        override fun pairingOpen() = phone.pairingOpen()
        override fun offerPairing(watchId: ByteArray, keys: PairingKeys) = phone.offerPairing(watchId, keys)
        override fun files(watchId: ByteArray, installed: Map<String, Long>): List<LinkFile> { seen = installed; return listOf(file) }
        override fun fileChunk(name: String, versionCode: Long, offset: Long, length: Int): ByteArray {
            require(name == file.name && versionCode == file.versionCode)
            return bytes.copyOfRange(offset.toInt(), minOf(bytes.size, offset.toInt() + length))
        }
    }

    @Test
    fun `a watch reads an offered file in sealed chunks and gets every byte`() {
        val bytes = ByteArray(PhoneLink.FILE_CHUNK_MAX * 2 + 123) { (it * 31).toByte() }
        val phone = FilePhone(bytes)
        val key = connect(phone) { i, o -> WatchLinkClient(watchId).pair(i, o) }.keys.key
        val files = connect(phone) { i, o -> WatchLinkClient(watchId).files(i, o, key, mapOf("io.example.watch" to 31L)) }
        assertEquals(mapOf("io.example.watch" to 31L), phone.seen)
        val file = files.single()
        assertEquals(32, file.versionCode)
        val got = java.io.ByteArrayOutputStream()
        var offset = 0L
        while (offset < file.size) {
            val part = connect(phone) { i, o -> WatchLinkClient(watchId).fileChunk(i, o, key, file, offset, PhoneLink.FILE_CHUNK_MAX) }
            got.write(part); offset += part.size
        }
        assertContentEquals(file.sha256, LinkCrypto.sha256(got.toByteArray()))
    }

    @Test
    fun `a phone with nothing to offer lists no files`() {
        val phone = FakePhone()
        val key = paired(phone)
        assertTrue(connect(phone) { i, o -> WatchLinkClient(watchId).files(i, o, key, emptyMap()) }.isEmpty())
        val file = LinkFile("io.example.watch", 1, 10, ByteArray(32))
        val refused = assertFailsWith<LinkException> { connect(phone) { i, o -> WatchLinkClient(watchId).fileChunk(i, o, key, file, 0, 10) } }
        assertTrue("offers no files" in refused.message.orEmpty())
    }

    private class VersionPhone : PhoneLinkHandler by FakePhone() {
        val phone = FakePhone()
        var reported: Map<String, glucowatch.core.update.WatchVersions.Installed>? = null
        var askedForFiles = false
        override fun keyFor(watchId: ByteArray) = phone.keyFor(watchId)
        override fun pairingOpen() = phone.pairingOpen()
        override fun offerPairing(watchId: ByteArray, keys: PairingKeys) = phone.offerPairing(watchId, keys)
        override fun versions(watchId: ByteArray, installed: Map<String, glucowatch.core.update.WatchVersions.Installed>) { reported = installed }
        override fun files(watchId: ByteArray, installed: Map<String, Long>): List<LinkFile> { askedForFiles = true; return emptyList() }
    }

    @Test
    fun `a watch's version report reaches the phone with its names and is never a request for files`() {
        val phone = VersionPhone()
        val key = connect(phone) { i, o -> WatchLinkClient(watchId).pair(i, o) }.keys.key
        val installed = mapOf(
            "io.example.watch" to glucowatch.core.update.WatchVersions.Installed(40, "0.1.35"),
            "io.example.face" to glucowatch.core.update.WatchVersions.Installed(39, null),
        )
        assertTrue(connect(phone) { i, o -> WatchLinkClient(watchId).versions(i, o, key, installed) })
        assertEquals(installed, phone.reported)
        assertTrue(!phone.askedForFiles)
    }

    @Test
    fun `a version report under a wrong key is refused and records nothing`() {
        val phone = VersionPhone()
        connect(phone) { i, o -> WatchLinkClient(watchId).pair(i, o) }
        assertFailsWith<LinkException> {
            connect(phone) { i, o -> WatchLinkClient(watchId).versions(i, o, ByteArray(32) { 7 }, mapOf("a" to glucowatch.core.update.WatchVersions.Installed(1))) }
        }
        assertNull(phone.reported)
    }

    private class SensorPhone(val keeps: Set<String> = setOf(SensorBatch.KIND_BEATS)) : PhoneLinkHandler by FakePhone() {
        val phone = FakePhone()
        val kept = mutableMapOf<String, SensorBatch>()
        var stores = 0
        override fun keyFor(watchId: ByteArray) = phone.keyFor(watchId)
        override fun pairingOpen() = phone.pairingOpen()
        override fun offerPairing(watchId: ByteArray, keys: PairingKeys) = phone.offerPairing(watchId, keys)
        override fun sensor(watchId: ByteArray, batch: SensorBatch) {
            if (batch.kind !in keeps) throw LinkException("This phone does not keep ${batch.kind}")
            if (kept.put(watchId.contentToString() + batch.id, batch) == null) stores++
        }
    }

    private fun beats(count: Int, from: Long = now): List<BeatInterval> {
        var t = from
        return List(count) { val ibi = 850 + it % 7; t += ibi; BeatInterval(t, ibi) }
    }

    @Test
    fun `a beat batch reaches the phone whole and a resend is kept once`() {
        val phone = SensorPhone()
        val key = connect(phone) { i, o -> WatchLinkClient(watchId).pair(i, o) }.keys.key
        val batch = SensorBatch("n1-0", SensorBatch.KIND_BEATS, measured = false, beats = beats(3_000))
        assertTrue(connect(phone) { i, o -> WatchLinkClient(watchId).sensor(i, o, key, batch) })
        assertTrue(connect(phone) { i, o -> WatchLinkClient(watchId).sensor(i, o, key, batch) })
        val got = phone.kept.values.single()
        assertEquals(1, phone.stores)
        assertEquals(batch.beats, got.beats)
        assertEquals("n1-0", got.id)
        assertTrue(!got.measured)
    }

    @Test
    fun `the largest beat batch fits in one link message`() {
        val phone = SensorPhone()
        val key = connect(phone) { i, o -> WatchLinkClient(watchId).pair(i, o) }.keys.key
        val batch = SensorBatch("big", SensorBatch.KIND_BEATS, measured = true, beats = List(SensorBatch.MAX_BEATS) { BeatInterval(now + it * 2_000L, 1_000) })
        assertTrue(connect(phone) { i, o -> WatchLinkClient(watchId).sensor(i, o, key, batch) })
        assertEquals(SensorBatch.MAX_BEATS, phone.kept.values.single().beats.size)
    }

    @Test
    fun `a batch breaks no rule of its own`() {
        assertFailsWith<IllegalArgumentException> { SensorBatch("a", SensorBatch.KIND_BEATS, false, emptyList()) }
        assertFailsWith<IllegalArgumentException> { SensorBatch("a", SensorBatch.KIND_BEATS, false, listOf(BeatInterval(now, 800), BeatInterval(now, 800))) }
        assertFailsWith<IllegalArgumentException> { SensorBatch("a", SensorBatch.KIND_BEATS, false, listOf(BeatInterval(now, 0))) }
        assertFailsWith<IllegalArgumentException> { SensorBatch("a/b", SensorBatch.KIND_BEATS, false, listOf(BeatInterval(now, 800))) }
        assertFailsWith<IllegalArgumentException> { SensorBatch("a", SensorBatch.KIND_BEATS, false, List(SensorBatch.MAX_BEATS + 1) { BeatInterval(now + it * 1_000L, 900) }) }
        assertEquals(1_700L, SensorBatch("a", SensorBatch.KIND_BEATS, false, listOf(BeatInterval(now, 800), BeatInterval(now + 900, 900))).spanMs)
    }

    @Test
    fun `a phone that does not keep a kind refuses it and the watch learns why`() {
        val phone = SensorPhone(keeps = emptySet())
        val key = connect(phone) { i, o -> WatchLinkClient(watchId).pair(i, o) }.keys.key
        val e = assertFailsWith<LinkException> {
            connect(phone) { i, o -> WatchLinkClient(watchId).sensor(i, o, key, SensorBatch("p1", "ppg", true, beats(2))) }
        }
        assertTrue("does not keep" in e.message.orEmpty(), e.message)
        assertTrue(phone.kept.isEmpty())
    }

    @Test
    fun `a phone app with no sensor handler refuses the batch, never drops it with an OK`() {
        val phone = FakePhone()
        val key = paired(phone)
        assertFailsWith<LinkException> {
            connect(phone) { i, o -> WatchLinkClient(watchId).sensor(i, o, key, SensorBatch("x", SensorBatch.KIND_BEATS, false, beats(2))) }
        }
    }

    @Test
    fun `a phone app from before the sensor request answers unknown and the watch keeps its batch`() {
        // What PhoneLinkServer of 0.1.40 answers any kind it does not know, before it opens the sealed body.
        val oldPhone = { input: InputStream, output: OutputStream ->
            val link = Frames(input, output)
            val request = java.io.DataInputStream(link.receive().inputStream())
            request.readInt(); val kind = request.readByte().toInt()
            link.error("Unknown request $kind")
        }
        val toPhone = PipedOutputStream(); val phoneIn = PipedInputStream(toPhone, 1 shl 20)
        val toWatch = PipedOutputStream(); val watchIn = PipedInputStream(toWatch, 1 shl 16)
        val server = thread { oldPhone(phoneIn, toWatch); toWatch.close() }
        val sent = WatchLinkClient(watchId).sensor(watchIn, toPhone, ByteArray(32), SensorBatch("x", SensorBatch.KIND_BEATS, false, beats(2)))
        toPhone.close(); server.join(5_000)
        assertTrue(!sent)
    }

    @Test
    fun `a batch under a wrong key is refused and nothing is kept`() {
        val phone = SensorPhone()
        connect(phone) { i, o -> WatchLinkClient(watchId).pair(i, o) }
        assertFailsWith<LinkException> {
            connect(phone) { i, o -> WatchLinkClient(watchId).sensor(i, o, ByteArray(32) { 7 }, SensorBatch("x", SensorBatch.KIND_BEATS, false, beats(2))) }
        }
        assertTrue(phone.kept.isEmpty())
    }

    private class LogPhone : PhoneLinkHandler by FakePhone() {
        val phone = FakePhone()
        val kept = mutableListOf<String>()
        override fun keyFor(watchId: ByteArray) = phone.keyFor(watchId)
        override fun pairingOpen() = phone.pairingOpen()
        override fun offerPairing(watchId: ByteArray, keys: PairingKeys) = phone.offerPairing(watchId, keys)
        override fun log(watchId: ByteArray, lines: List<String>) { kept += lines }
    }

    @Test
    fun `a watch's refresh-log lines reach the phone as sent`() {
        val phone = LogPhone()
        val key = connect(phone) { i, o -> WatchLinkClient(watchId).pair(i, o) }.keys.key
        val lines = listOf(
            "2026-12-23 20:00:00,alarm,phone,ok,3,bluetooth,89,false,false,false,2026-12-23 20:00:00,0,2026-12-23 19:57:00,,true,0,2",
            "2026-12-23 20:05:00,alarm,phone,error: Phone: not answering,8,bluetooth,89,false,false,false,,,,,true,1,2",
        )
        assertTrue(connect(phone) { i, o -> WatchLinkClient(watchId).log(i, o, key, lines) })
        assertEquals(lines, phone.kept)
        assertTrue(connect(phone) { i, o -> WatchLinkClient(watchId).log(i, o, key, emptyList()) })
    }

    @Test
    fun `a phone app with no log handler refuses the lines, and a wrong key keeps nothing`() {
        val bare = FakePhone()
        val key = connect(bare) { i, o -> WatchLinkClient(watchId).pair(i, o) }.keys.key
        val refused = assertFailsWith<LinkException> { connect(bare) { i, o -> WatchLinkClient(watchId).log(i, o, key, listOf("x")) } }
        assertTrue("keeps no watch log" in refused.message.orEmpty())
        val phone = LogPhone()
        connect(phone) { i, o -> WatchLinkClient(watchId).pair(i, o) }
        assertFailsWith<LinkException> { connect(phone) { i, o -> WatchLinkClient(watchId).log(i, o, ByteArray(32) { 7 }, listOf("x")) } }
        assertTrue(phone.kept.isEmpty())
    }

    @Test
    fun `a phone app from before the log request answers unknown and the watch keeps its lines`() {
        val oldPhone = { input: InputStream, output: OutputStream ->
            val link = Frames(input, output)
            val request = java.io.DataInputStream(link.receive().inputStream())
            request.readInt(); val kind = request.readByte().toInt()
            link.error("Unknown request $kind")
        }
        val toPhone = PipedOutputStream(); val phoneIn = PipedInputStream(toPhone, 1 shl 20)
        val toWatch = PipedOutputStream(); val watchIn = PipedInputStream(toWatch, 1 shl 16)
        val server = thread { oldPhone(phoneIn, toWatch); toWatch.close() }
        val sent = WatchLinkClient(watchId).log(watchIn, toPhone, ByteArray(32), listOf("x"))
        toPhone.close(); server.join(5_000)
        assertTrue(!sent)
    }

    @Test
    fun `the watch never sends more log lines than the phone takes`() {
        assertFailsWith<IllegalArgumentException> {
            WatchLinkClient(watchId).log(PipedInputStream(), PipedOutputStream(), ByteArray(32), List(PhoneLink.LOG_MAX_LINES + 1) { "x" })
        }
    }
}
