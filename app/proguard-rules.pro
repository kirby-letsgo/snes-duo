# SNES Duo release rules (Plan 8). The JNI rules are in engine/consumer-rules.pro, next to the native code.

# Readable stack traces, retraced with the mapping attached to each release (snesduo-<version>-mapping.txt).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Log lines name exception classes (e.javaClass.simpleName), so keep those names readable.
-keepnames class * extends java.lang.Throwable
