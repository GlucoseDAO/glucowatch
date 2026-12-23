package glucowatch.core.link

import glucowatch.core.CacheFormat
import glucowatch.core.CareLinkToken
import glucowatch.core.GlucoseReading
import glucowatch.core.LoopStatus
import glucowatch.core.NightscoutApi
import glucowatch.core.Prediction
import glucowatch.core.Region
import glucowatch.core.Treatment
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * The link between the watch app and the optional phone app, over a Bluetooth RFCOMM socket.
 * The watch opens one connection per request and the phone answers it. Pairing agrees on a key
 * (see [PairingKeyPair]); every later request and answer is sealed with it. docs/phone-link.md
 * describes the exchange.
 */
object PhoneLink {
    /** The phone's RFCOMM service record. Fixed: another value breaks every installed pairing. */
    val SERVICE_UUID: UUID = UUID.fromString("7d0c6a8e-2f41-4b9a-b3e5-1c9f0a6d42e7")
    const val SERVICE_NAME = "GlucoWatch"
    // Version 3 adds the pump's percent-of-profile flag to relayed treatments.
    const val VERSION = 3

    /** Where pairing starts in GlucoPhone, as the watch tells the user. Keep it in step with the phone's Connect tab. */
    const val PHONE_PAIR_PATH = "Connect tab → Watch → Pair a watch"
    const val ID_BYTES = 16

    /** [Prediction.modelId] of a forecast made on the phone; also the watch setting that selects it. */
    const val MODEL_ID = "phone"

    internal const val PAIR = 1
    internal const val SYNC = 2
    internal const val ACCOUNT = 3

    /** Added after [VERSION] 1 shipped: a phone app without it answers "Unknown request". */
    internal const val CARELINK = 4

    /**
     * Added in 0.1.28, without a version change: a phone app without them answers "Unknown request", which the watch
     * reads as "no files". The watch tells the phone which of its packages it runs, and the phone lists the files it
     * offers ([LinkFile]); the watch then reads one in chunks of at most [FILE_CHUNK_MAX] bytes, each sealed like any
     * answer. The protocol only moves bytes: what a file is for, and whether to use it, is for the two ends to judge.
     */
    internal const val FILES = 5
    internal const val FILE_CHUNK = 6
    const val FILE_CHUNK_MAX = 512 * 1024

    /**
     * Added in 0.1.35, without a version change: the watch says which GlucoWatch packages it runs (name, version code,
     * version name), only so the phone can show them beside the watch. A request of its own and never [FILES]: a
     * phone that offers packages takes a [FILES] request as a watch waiting for an update. A phone app without it
     * answers "Unknown request" and nothing is recorded.
     */
    internal const val VERSIONS = 7

    /**
     * Added after 0.1.40 (D43), without a version change: the watch sends what it recorded, one [SensorBatch] a
     * request, and deletes the batch only after the phone's answer. A phone app without it answers "Unknown request",
     * which the watch reads as "keep it for a later phone"; a phone that does not know the batch's kind refuses it
     * with an error, and the watch keeps that batch too.
     */
    internal const val SENSOR = 8

    /**
     * Added in 0.1.45, without a version change: the watch sends the lines of its refresh log the phone has not had
     * ([glucowatch.core.FetchLogText]), at most [LOG_MAX_LINES] lines of at most [LOG_MAX_LINE] characters, so the
     * phone can share them with its own. A phone app without it answers "Unknown request", which the watch reads as
     * "keep them for a later phone".
     */
    internal const val LOG = 9
    const val LOG_MAX_LINES = 4_000
    const val LOG_MAX_LINE = 1_000
    const val FILE_MAX = 256L * 1024 * 1024
    internal const val OK = 0
    internal const val ERROR = 1
    internal const val MAX_MESSAGE = 1 shl 20
    private const val CHALLENGE_BYTES = 16
    private const val REQUEST = 1
    private const val ANSWER = 2

    /** Binds a sealed message to its direction, its kind and the watch, so none can be replayed as another. */
    internal fun aad(direction: Int, kind: Int, watchId: ByteArray) = byteArrayOf(direction.toByte(), kind.toByte()) + watchId

    /** Asks with a fresh challenge and checks that the sealed answer carries it back. */
    internal fun request(link: Frames, watchId: ByteArray, key: ByteArray, kind: Int, body: DataOutputStream.() -> Unit): ByteArray {
        val challenge = LinkCrypto.randomBytes(CHALLENGE_BYTES)
        val sealed = LinkCrypto.seal(key, aad(REQUEST, kind, watchId), message { write(challenge); body() })
        link.send(message { writeInt(VERSION); writeByte(kind); write(watchId); writeBlob(sealed) })
        val answer = LinkCrypto.open(key, aad(ANSWER, kind, watchId), link.receiveOk().read { readBlob() })
        if (!answer.copyOfRange(0, CHALLENGE_BYTES).contentEquals(challenge)) throw LinkException("The phone answered another request")
        return answer.copyOfRange(CHALLENGE_BYTES, answer.size)
    }

    /** Opens a watch's request and seals [answer] to it under the same challenge. */
    internal fun answer(link: Frames, watchId: ByteArray, key: ByteArray, kind: Int, sealed: ByteArray, answer: (DataInputStream) -> ByteArray) {
        val plain = LinkCrypto.open(key, aad(REQUEST, kind, watchId), sealed)
        val challenge = plain.copyOfRange(0, CHALLENGE_BYTES)
        val payload = plain.copyOfRange(CHALLENGE_BYTES, plain.size).read { answer(this) }
        link.ok { writeBlob(LinkCrypto.seal(key, aad(ANSWER, kind, watchId), challenge + payload)) }
    }
}

/** The phone's own sources, which a watch can copy. */
enum class LinkSource { DEMO, SHARE, NIGHTSCOUT, CARELINK }

/** The phone's login, sent when the user copies it to the watch. */
data class LinkAccount(
    val source: LinkSource,
    val username: String = "",
    val password: String = "",
    val region: Region = Region.OUS,
    val nightscoutUrl: String = "",
    val nightscoutToken: String = "",
    val nightscoutApi: NightscoutApi = NightscoutApi.V1,
)

/** What the phone relays: the last day from its own source, and a forecast if the watch asked for one. */
data class LinkSnapshot(
    /** Stands for the phone's account and changes with it, so the watch never merges two accounts. */
    val upstream: String,
    /** "Dexcom Share", "Nightscout" or "Demo data", for the watch's source line. */
    val sourceLabel: String,
    val readings: List<GlucoseReading>,
    val treatments: List<Treatment> = emptyList(),
    val loop: LoopStatus? = null,
    val forecast: Prediction? = null,
    /** Why the phone's last fetch failed, if it did. */
    val error: String? = null,
)

/**
 * A file the phone offers the watch: in the full build (D17), the watch packages of a newer release. [name] is the
 * package name, [versionCode] its version, [sha256] the digest of its [size] bytes.
 */
class LinkFile(val name: String, val versionCode: Long, val size: Long, val sha256: ByteArray) {
    init {
        require(name.isNotBlank() && name.length <= 200) { "A file name of 1 to 200 characters" }
        require(size in 1..PhoneLink.FILE_MAX) { "A file of 1 byte to ${PhoneLink.FILE_MAX} bytes" }
        require(sha256.size == 32) { "A SHA-256 digest" }
    }
}

/** A pairing both sides have agreed on, before the watch's user confirms the code. */
class PairingOffer(val phoneId: ByteArray, val phoneName: String, val keys: PairingKeys)

/** The watch's end. Each call is one connection: [input] and [output] are the socket's streams. */
class WatchLinkClient(private val watchId: ByteArray) {
    init {
        require(watchId.size == PhoneLink.ID_BYTES)
    }

    fun pair(input: InputStream, output: OutputStream): PairingOffer {
        val link = Frames(input, output)
        val own = PairingKeyPair.generate()
        link.send(message { writeInt(PhoneLink.VERSION); writeByte(PhoneLink.PAIR); write(watchId); writeBlob(own.commitment) })
        val phone = link.receiveOk()
        val (phoneId, phonePublic, phoneName) = phone.read { Triple(readBytes(PhoneLink.ID_BYTES), readBlob(), readText()) }
        link.send(message { writeBlob(own.publicKey) })
        link.receiveOk()
        return PairingOffer(phoneId, phoneName, own.agree(phonePublic, watchId, phoneId, own.publicKey, phonePublic))
    }

    /** [horizonMinutes] above 0 asks the phone for its forecast too. */
    fun sync(input: InputStream, output: OutputStream, key: ByteArray, horizonMinutes: Int): LinkSnapshot =
        PhoneLink.request(Frames(input, output), watchId, key, PhoneLink.SYNC) { writeInt(horizonMinutes) }.read { readSnapshot() }

    fun account(input: InputStream, output: OutputStream, key: ByteArray): LinkAccount =
        PhoneLink.request(Frames(input, output), watchId, key, PhoneLink.ACCOUNT) {}.read { readAccount() }

    /** Moves the phone's CareLink sign-in to the watch; the phone keeps no copy (see [PhoneLinkHandler.handOverCareLink]). */
    fun carelink(input: InputStream, output: OutputStream, key: ByteArray): CareLinkToken {
        val text = try {
            PhoneLink.request(Frames(input, output), watchId, key, PhoneLink.CARELINK) {}.read { readText() }
        } catch (e: LinkException) {
            if (e.message.orEmpty().startsWith("Unknown request")) throw LinkException("Update the phone app: this one cannot pass on a CareLink sign-in")
            throw e
        }
        return CareLinkToken.decode(text) ?: throw LinkException("The phone has no CareLink sign-in. Sign in to CareLink in the phone app first")
    }

    /**
     * Tells the phone which versions of its packages this watch runs ([installed], package to versionCode) and reads
     * the files it offers. A phone app from before 0.1.28 offers none.
     */
    fun files(input: InputStream, output: OutputStream, key: ByteArray, installed: Map<String, Long>): List<LinkFile> = try {
        PhoneLink.request(Frames(input, output), watchId, key, PhoneLink.FILES) {
            writeInt(installed.size); installed.forEach { (name, code) -> writeText(name); writeLong(code) }
        }.read { readFiles() }
    } catch (e: LinkException) {
        if (e.message.orEmpty().startsWith("Unknown request")) emptyList() else throw e
    }

    /**
     * Tells the phone what this watch runs ([installed], package to version), for the phone to show. False when the
     * phone app is from before 0.1.35 and does not know the request.
     */
    fun versions(input: InputStream, output: OutputStream, key: ByteArray, installed: Map<String, glucowatch.core.update.WatchVersions.Installed>): Boolean = try {
        PhoneLink.request(Frames(input, output), watchId, key, PhoneLink.VERSIONS) {
            writeInt(installed.size); installed.forEach { (name, version) -> writeText(name); writeLong(version.code); writeText(version.name.orEmpty()) }
        }
        true
    } catch (e: LinkException) {
        if (e.message.orEmpty().startsWith("Unknown request")) false else throw e
    }

    /**
     * Sends one recorded [batch]. True once the phone kept it, so the watch may delete it; false when the phone app is
     * from 0.1.40 or before and does not know the request, and the batch waits for an updated phone. Any other refusal
     * (a kind the phone does not keep, a full store) is a [LinkException], and the batch waits as well.
     */
    fun sensor(input: InputStream, output: OutputStream, key: ByteArray, batch: SensorBatch): Boolean = try {
        val kept = PhoneLink.request(Frames(input, output), watchId, key, PhoneLink.SENSOR) { writeSensorBatch(batch) }.read { readInt() }
        if (kept != batch.beats.size) throw LinkException("The phone kept $kept of ${batch.beats.size} beats")
        true
    } catch (e: LinkException) {
        if (e.message.orEmpty().startsWith("Unknown request")) false else throw e
    }

    /**
     * Sends refresh-log [lines]. True once the phone kept them; false when the phone app is from before 0.1.45 and does
     * not know the request. Any other refusal is a [LinkException].
     */
    fun log(input: InputStream, output: OutputStream, key: ByteArray, lines: List<String>): Boolean = try {
        require(lines.size <= PhoneLink.LOG_MAX_LINES && lines.all { it.length <= PhoneLink.LOG_MAX_LINE }) { "A log of at most ${PhoneLink.LOG_MAX_LINES} short lines" }
        val kept = PhoneLink.request(Frames(input, output), watchId, key, PhoneLink.LOG) { writeInt(lines.size); lines.forEach { writeText(it) } }.read { readInt() }
        if (kept != lines.size) throw LinkException("The phone kept $kept of ${lines.size} log lines")
        true
    } catch (e: LinkException) {
        if (e.message.orEmpty().startsWith("Unknown request")) false else throw e
    }

    /** [length] bytes of [file] from [offset]; fewer only at its end. */
    fun fileChunk(input: InputStream, output: OutputStream, key: ByteArray, file: LinkFile, offset: Long, length: Int): ByteArray {
        require(offset in 0 until file.size && length in 1..PhoneLink.FILE_CHUNK_MAX)
        val bytes = PhoneLink.request(Frames(input, output), watchId, key, PhoneLink.FILE_CHUNK) {
            writeText(file.name); writeLong(file.versionCode); writeLong(offset); writeInt(length)
        }.read { readBlob() }
        if (bytes.isEmpty() || bytes.size > length || offset + bytes.size > file.size) throw LinkException("The phone sent a wrong part of ${file.name}")
        return bytes
    }
}

private fun DataInputStream.readFiles(): List<LinkFile> {
    val count = readInt()
    if (count !in 0..16) throw LinkException("The phone offered $count files")
    return List(count) { LinkFile(readText(), readLong(), readLong(), readBlob()) }
}

/** What the phone app provides to [PhoneLinkServer]. Called on the connection's thread. */
interface PhoneLinkHandler {
    val phoneId: ByteArray
    val phoneName: String

    /** Whether the user started pairing on the phone. A watch that asks at any other time is turned away. */
    fun pairingOpen(): Boolean

    /** Both screens now show [keys]'s code. The phone keeps the key only once its user confirms. */
    fun offerPairing(watchId: ByteArray, keys: PairingKeys)

    /** The key of a watch this phone has paired with, or null. */
    fun keyFor(watchId: ByteArray): ByteArray?

    fun snapshot(horizonMinutes: Int): LinkSnapshot

    fun account(): LinkAccount

    /** The answer to a [PhoneLink.SYNC] request was written to the watch; not called when writing it failed. */
    fun synced() {}

    /**
     * The phone's CareLink sign-in as [CareLinkToken.encode] JSON, which the phone then forgets, or
     * null without one. CareLink rotates the refresh token on every use, so a sign-in kept on two
     * devices logs both out at the second refresh: it moves, it is not copied.
     */
    fun handOverCareLink(): String? = null

    /** The files to offer a watch that runs [installed] (package to versionCode). None unless a full build adds some. */
    fun files(watchId: ByteArray, installed: Map<String, Long>): List<LinkFile> = emptyList()

    /** The watch [watchId] says what it runs (package to version). Nothing is offered in return. */
    fun versions(watchId: ByteArray, installed: Map<String, glucowatch.core.update.WatchVersions.Installed>) {}

    /**
     * The watch [watchId] sends a [batch] it recorded. Return only once it is kept: the watch deletes its copy on the
     * answer. The same batch may come again (an answer lost on the way); keep it once. Throw a [LinkException] for a
     * kind this phone does not keep, and the watch keeps the batch.
     */
    fun sensor(watchId: ByteArray, batch: SensorBatch): Unit = throw LinkException("This phone keeps no sensor data")

    /**
     * The watch [watchId] sends refresh-log [lines] the phone has not had (the same line may come twice after a lost
     * answer; keep it once). Return once they are kept.
     */
    fun log(watchId: ByteArray, lines: List<String>): Unit = throw LinkException("This phone keeps no watch log")

    /** [length] bytes of the offered file [name] at [versionCode] from [offset]. */
    fun fileChunk(name: String, versionCode: Long, offset: Long, length: Int): ByteArray = throw LinkException("This phone offers no files")
}

/** The phone's end: answers the one request that arrives on a connection. Never throws [LinkException]. */
object PhoneLinkServer {
    fun serve(input: InputStream, output: OutputStream, handler: PhoneLinkHandler) {
        val link = Frames(input, output)
        try {
            val request = DataInputStream(link.receive().inputStream())
            if (request.readInt() != PhoneLink.VERSION) {
                throw LinkException("The watch and the phone run different versions of GlucoWatch. Update both.")
            }
            val kind = request.readByte().toInt()
            val watchId = request.readBytes(PhoneLink.ID_BYTES)
            when (kind) {
                PhoneLink.PAIR -> pair(link, handler, watchId, request.readBlob())
                PhoneLink.SYNC, PhoneLink.ACCOUNT, PhoneLink.CARELINK, PhoneLink.FILES, PhoneLink.FILE_CHUNK, PhoneLink.VERSIONS, PhoneLink.SENSOR, PhoneLink.LOG -> {
                    val key = handler.keyFor(watchId) ?: throw LinkException("This phone does not know this watch. Pair them again.")
                    PhoneLink.answer(link, watchId, key, kind, request.readBlob()) { body ->
                        when (kind) {
                            PhoneLink.SYNC -> message { writeSnapshot(handler.snapshot(body.readInt())) }
                            PhoneLink.ACCOUNT -> message { writeAccount(handler.account()) }
                            PhoneLink.FILES -> {
                                val count = body.readInt()
                                if (count !in 0..16) throw LinkException("The watch listed $count packages")
                                val installed = (0 until count).associate { body.readText() to body.readLong() }
                                val files = handler.files(watchId, installed).take(16)
                                message { writeInt(files.size); files.forEach { writeText(it.name); writeLong(it.versionCode); writeLong(it.size); writeBlob(it.sha256) } }
                            }
                            PhoneLink.FILE_CHUNK -> {
                                val name = body.readText(); val code = body.readLong(); val offset = body.readLong(); val length = body.readInt()
                                if (offset < 0 || length !in 1..PhoneLink.FILE_CHUNK_MAX) throw LinkException("A wrong part was asked for")
                                message { writeBlob(handler.fileChunk(name, code, offset, length)) }
                            }
                            PhoneLink.VERSIONS -> {
                                val count = body.readInt()
                                if (count !in 0..16) throw LinkException("The watch listed $count packages")
                                handler.versions(watchId, (0 until count).associate {
                                    val name = body.readText(); val code = body.readLong()
                                    name to glucowatch.core.update.WatchVersions.Installed(code, body.readText().takeIf(String::isNotBlank))
                                })
                                message { writeInt(0) }
                            }
                            PhoneLink.SENSOR -> {
                                val batch = body.readSensorBatch()
                                handler.sensor(watchId, batch)
                                message { writeInt(batch.beats.size) }
                            }
                            PhoneLink.LOG -> {
                                val count = body.readInt()
                                if (count !in 0..PhoneLink.LOG_MAX_LINES) throw LinkException("The watch sent $count log lines")
                                val lines = List(count) { body.readText().also { if (it.length > PhoneLink.LOG_MAX_LINE) throw LinkException("A log line too long") } }
                                handler.log(watchId, lines)
                                message { writeInt(lines.size) }
                            }
                            else -> message { writeText(handler.handOverCareLink().orEmpty()) }
                        }
                    }
                    if (kind == PhoneLink.SYNC) handler.synced()
                }
                else -> throw LinkException("Unknown request $kind")
            }
        } catch (e: EOFException) {
            // The watch hung up; nobody is left to tell.
        } catch (e: Exception) {
            runCatching { link.error(e.message ?: e.javaClass.simpleName) }
        }
    }

    private fun pair(link: Frames, handler: PhoneLinkHandler, watchId: ByteArray, commitment: ByteArray) {
        if (!handler.pairingOpen()) throw LinkException("On the phone, open GlucoPhone: ${PhoneLink.PHONE_PAIR_PATH}. Leave this watch searching while you do that.")
        val own = PairingKeyPair.generate()
        link.ok { write(handler.phoneId); writeBlob(own.publicKey); writeText(handler.phoneName) }
        val watchPublic = link.receive().read { readBlob() }
        if (!LinkCrypto.sha256(watchPublic).contentEquals(commitment)) throw LinkException("The watch's key does not match what it announced")
        val keys = own.agree(watchPublic, watchId, handler.phoneId, watchPublic, own.publicKey)
        handler.offerPairing(watchId, keys)
        link.ok {}
    }
}

/** Length-prefixed messages over a stream. An answer starts with [PhoneLink.OK] or [PhoneLink.ERROR]. */
internal class Frames(input: InputStream, output: OutputStream) {
    private val input = DataInputStream(input)
    private val output = DataOutputStream(output)

    fun send(bytes: ByteArray) {
        output.writeBlob(bytes)
        output.flush()
    }

    fun receive(): ByteArray = input.readBlob()

    fun ok(body: DataOutputStream.() -> Unit) = send(message { writeByte(PhoneLink.OK); body() })

    fun error(text: String) = send(message { writeByte(PhoneLink.ERROR); writeText(text) })

    /** The answer after its status byte; an error answer becomes a [LinkException] with the other side's text. */
    fun receiveOk(): ByteArray {
        val answer = receive()
        if (answer.isEmpty()) throw LinkException("Empty answer from the other side")
        if (answer[0].toInt() == PhoneLink.ERROR) throw LinkException(answer.copyOfRange(1, answer.size).read { readText() })
        return answer.copyOfRange(1, answer.size)
    }
}

internal fun message(write: DataOutputStream.() -> Unit): ByteArray =
    ByteArrayOutputStream().also { DataOutputStream(it).apply(write).flush() }.toByteArray()

internal fun <T> ByteArray.read(block: DataInputStream.() -> T): T = try {
    DataInputStream(inputStream()).block()
} catch (e: EOFException) {
    throw LinkException("Message from the other side is cut short")
}

internal fun DataOutputStream.writeBlob(bytes: ByteArray) {
    writeInt(bytes.size)
    write(bytes)
}

internal fun DataInputStream.readBlob(): ByteArray {
    val size = readInt()
    if (size !in 0..PhoneLink.MAX_MESSAGE) throw LinkException("Message from the other side has a bad length")
    return readBytes(size)
}

internal fun DataInputStream.readBytes(size: Int) = ByteArray(size).also(::readFully)

internal fun DataOutputStream.writeText(text: String) = writeBlob(text.toByteArray(Charsets.UTF_8))

internal fun DataInputStream.readText() = String(readBlob(), Charsets.UTF_8)

private fun DataOutputStream.writeSnapshot(s: LinkSnapshot) {
    writeText(s.upstream)
    writeText(s.sourceLabel)
    writeText(s.error.orEmpty())
    writeText(CacheFormat.encodeReadings(s.readings))
    writeText(CacheFormat.encodeTreatments(s.treatments))
    writeText(CacheFormat.encodeLoop(s.loop))
    writeText(CacheFormat.encodePrediction(s.forecast))
}

private fun DataInputStream.readSnapshot() = LinkSnapshot(
    upstream = readText(),
    sourceLabel = readText(),
    error = readText().ifEmpty { null },
    readings = CacheFormat.decodeReadings(readText()),
    treatments = CacheFormat.decodeTreatments(readText()),
    loop = CacheFormat.decodeLoop(readText()),
    forecast = CacheFormat.decodePrediction(readText()),
)

private fun DataOutputStream.writeAccount(a: LinkAccount) {
    listOf(a.source.name, a.username, a.password, a.region.name, a.nightscoutUrl, a.nightscoutToken, a.nightscoutApi.name).forEach(::writeText)
}

private fun DataInputStream.readAccount(): LinkAccount {
    val f = List(7) { readText() }
    fun <E : Enum<E>> parse(values: Array<E>, name: String) = values.firstOrNull { it.name == name } ?: throw LinkException("Unknown value '$name' from the phone")
    return LinkAccount(parse(LinkSource.entries.toTypedArray(), f[0]), f[1], f[2], parse(Region.entries.toTypedArray(), f[3]), f[4], f[5], parse(NightscoutApi.entries.toTypedArray(), f[6]))
}
