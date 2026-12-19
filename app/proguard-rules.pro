# Moin Battle R8 / ProGuard Hardening Rules
# Preserve Firestore/JSON data models while obfuscating application internals
# and stripping verbose debug logging in release builds.

-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*

# Keep Firestore and data model classes used for serialization/deserialization
-keep class com.example.data.model.** { *; }
-keep class com.example.payment.** { *; }

# Keep AndroidX / Firebase / Play Integrity reflective hooks
-keepclassmembers class * {
    @androidx.annotation.Keep *;
    @com.google.firebase.firestore.PropertyName *;
}
-keep @com.google.firebase.firestore.IgnoreExtraProperties class * { *; }
-keep class com.google.android.play.core.integrity.** { *; }
-keep class com.google.firebase.appcheck.** { *; }

# Strip debug, verbose, info logs and printStackTrace from production release APKs
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
-assumenosideeffects class com.example.error.AppLogger {
    public static void v(...);
    public static void d(...);
    public static void i(...);
}
-assumenosideeffects class java.lang.Throwable {
    public void printStackTrace();
    public void printStackTrace(java.io.PrintStream);
    public void printStackTrace(java.io.PrintWriter);
}
