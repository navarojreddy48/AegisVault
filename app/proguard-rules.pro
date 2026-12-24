# AegisVault ProGuard / R8 rules
# Note: app/build.gradle.kts currently keeps isMinifyEnabled = false.
# These rules preserve Google Tink and Bouncy Castle lightweight APIs when R8 shrinking is enabled.

# Google Tink (and shaded protobuf internals used by Tink)
-keep class com.google.crypto.tink.** { *; }
-keep class com.google.crypto.tink.shaded.protobuf.** { *; }
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*
-dontwarn javax.annotation.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.j2objc.annotations.**
-dontwarn org.joda.time.**
-dontwarn sun.misc.Unsafe
-dontwarn java.lang.ClassValue

# Bouncy Castle lightweight API (Argon2id v1.3, not registered as a JCA provider)
-keep class org.bouncycastle.crypto.generators.Argon2BytesGenerator { *; }
-keep class org.bouncycastle.crypto.params.Argon2Parameters { *; }
-keep class org.bouncycastle.crypto.params.Argon2Parameters$Builder { *; }
-dontwarn org.bouncycastle.**

# Strip verbose debug logging calls if any ever enter a dependency
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

