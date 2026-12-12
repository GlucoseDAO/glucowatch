package io.github.antonkulaga.glucowatch.phone

/** The first sentence of the question asked before a large model is imported. */
internal object LargeModelQuestion {
    private const val MIB = 1024L * 1024

    /** [known] false: nobody stated the model's size, and [bytes] is only how far the copy had come. */
    fun size(bytes: Long, known: Boolean): String =
        if (known) "This model is ${bytes / MIB} MB."
        else "This model is over ${PhoneModelRuntime.ASK_ABOVE_BYTES / MIB} MB; its full size is not known."
}
