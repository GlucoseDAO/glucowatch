package io.github.antonkulaga.glucowatch.phone

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import java.io.File
import java.io.IOException

/**
 * The copy of a made file to the place a person chose, outside the screen that asked, like [ReportMaker]: a screen built anew
 * during the copy waits for the same one. The file itself stays until a screen has the result, so it can be offered again.
 */
internal object PlacedCopy {
    private class Work(val to: Uri, val job: Deferred<Result<Unit>>)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Work? = null
    val busy get() = work?.job?.isActive == true

    /** For tests only: how often a place was asked for. */
    var asked = 0

    /** Main thread. [pause] is for tests only: it holds the copy with half of the file written. */
    fun begin(resolver: ContentResolver, file: File, to: Uri, pause: Long = 0) {
        work = Work(to, scope.async {
            try {
                resolver.openOutputStream(to)?.use { out -> file.inputStream().use {
                    if (pause > 0) { out.write(ByteArray((file.length() / 2).toInt()).also { half -> java.io.DataInputStream(it).readFully(half) }); out.flush(); delay(pause) }
                    it.copyTo(out)
                } } ?: throw IOException("Could not write the file")
                Result.success(Unit)
            } catch (e: Exception) { Result.failure(e) }
        })
    }

    /** How the copy to [to] ended. One that the app's end cut off has failed. */
    suspend fun result(to: Uri): Result<Unit> = work?.takeIf { it.to == to }?.job?.await() ?: Result.failure(IOException("The app was closed during the copy"))
}
