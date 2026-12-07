-dontwarn **
# lz4-java picks its compressor by class name (TsFile's default compression): R8 must not rename or drop it.
-keep class net.jpountz.** { *; }
# Parquet picks encodings and codecs by class name too.
-keep class org.apache.parquet.** { *; }
-keep class shaded.parquet.** { *; }
-keep class blue.strategic.parquet.** { *; }
# TsFile names its encryptor, compressors and encoders in configuration and loads them by class name.
-keep class org.apache.tsfile.** { *; }
-keep class org.xerial.snappy.** { *; }
