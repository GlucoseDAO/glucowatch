# ONNX Runtime JNI resolves these classes and members by their Java names.
# https://onnxruntime.ai/docs/build/android.html
# All but its telemetry, which nothing here calls once the manifest has dropped its start-up component (D59).
-keep class !ai.onnxruntime.TelemetryInitializer,!ai.onnxruntime.telemetry.**,ai.onnxruntime.** { *; }
# TsFile resolves its default no-encryption implementation by this exact class name.
-keep class org.apache.tsfile.encrypt.UNENCRYPTED { *; }
# Guard the primitive buffer representation used by dense storage. Optimized Android
# builds are checked for exact-value round trips; unused code and names can still shrink.
-keep,allowshrinking,allowobfuscation class glucowatch.core.store.DoubleArrayBuilder { *; }
-keep,allowshrinking,allowobfuscation class glucowatch.core.store.LongArrayBuilder { *; }
# The store uses Avro deflate and TsFile GZIP. These optional codecs are deliberately
# excluded in core/ (native libraries are not shipped); Android Avro also omits reflection.
-dontwarn com.github.luben.zstd.**
-dontwarn net.jpountz.lz4.**
-dontwarn org.tukaani.xz.**
-dontwarn org.xerial.snappy.Snappy
-dontwarn org.apache.avro.reflect.Nullable
-dontwarn org.apache.avro.reflect.ReflectionUtil
