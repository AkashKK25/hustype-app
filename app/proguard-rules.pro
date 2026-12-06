# Only used when you build with -Phushtype.minify=true

# sherpa-onnx is called from native code (JNI) by class/field/method name: never rename or strip it.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclasseswithmembernames class * { native <methods>; }

# commons-compress optionally references compression libraries we do not ship.
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
-dontwarn javax.annotation.**
