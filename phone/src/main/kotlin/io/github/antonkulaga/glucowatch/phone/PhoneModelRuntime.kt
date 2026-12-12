package io.github.antonkulaga.glucowatch.phone

import glucowatch.core.GlucosePredictor
import glucowatch.inference.ImportedModels
import java.io.File

object PhoneModelRuntime {
    /** The most a metadata or listing file read into memory may hold; a model's graph has no size limit. */
    const val MAX_BYTES = 128L * 1024 * 1024
    /** Above this a model is imported only after the person said yes: it may be slow and use much memory. */
    const val ASK_ABOVE_BYTES = 50L * 1024 * 1024
    const val supportsBundles = true
    fun load(file: File, metadata: File?, scalers: File?): GlucosePredictor = ImportedModels.load(file, metadata, scalers)
}
