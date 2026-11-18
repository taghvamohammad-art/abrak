-keep class org.bouncycastle.crypto.signers.Ed25519Signer { *; }
-keep class org.bouncycastle.math.ec.rfc8032.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn org.apache.commons.compress.**
-dontwarn org.brotli.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.tukaani.xz.**
-dontwarn org.objectweb.asm.**
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class ir.abrak.core.** { *** Companion; }
-keepclasseswithmembers class ir.abrak.core.** { kotlinx.serialization.KSerializer serializer(...); }

# WebRTC (voice calls): the native library finds these classes, fields and
# methods by name over JNI, so R8 must not rename or remove any of them.
-keep class org.webrtc.** { *; }
-keepclassmembers class * { @org.webrtc.CalledByNative *; @org.webrtc.CalledByNativeUnchecked *; }
-dontwarn org.webrtc.**
