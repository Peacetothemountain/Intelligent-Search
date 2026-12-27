# ProGuard and R8 rules for Intelligent Search - NG Designs

# Preserve source file and line numbers for deobfuscated crash reports
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Optimization & Obfuscation
-repackageclasses ""
-allowaccessmodification

# Strip verbose, debug, info and warning logs from release builds (several include package names or
# queries); errors stay for diagnosing crashes over adb.
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
}

# Assume Log.isLoggable returns false in release builds for dead-branch elimination
-assumevalues class android.util.Log {
    boolean isLoggable(java.lang.String, int) return false;
}

# Keep only ProfileInstallerInitializer after ignoring androidx.startup:startup-runtime's wildcard
# keep rule, allowing removed EmojiCompatInitializer and ProcessLifecycleInitializer to be stripped.
-keep class androidx.profileinstaller.ProfileInstallerInitializer { <init>(); }
-assumenosideeffects class androidx.startup.StartupLogger { public static <methods>; }

# Replace Kotlin Intrinsics null-check helpers with single-instruction null checks, dropping thousands of
# parameter-name and expression string constants from release DEX while preserving NPE fail-fast behavior.
-convertchecknotnull class kotlin.jvm.internal.Intrinsics {
    static void checkNotNull(java.lang.Object);
    static void checkNotNull(java.lang.Object, java.lang.String);
    static void checkExpressionValueIsNotNull(java.lang.Object, java.lang.String);
    static void checkNotNullExpressionValue(java.lang.Object, java.lang.String);
    static void checkReturnedValueIsNotNull(java.lang.Object, java.lang.String);
    static void checkFieldIsNotNull(java.lang.Object, java.lang.String);
    static void checkParameterIsNotNull(java.lang.Object, java.lang.String);
    static void checkNotNullParameter(java.lang.Object, java.lang.String);
}



# ML Kit creates its registrars by reflection, but its own rule keeps only their names, not the constructors.
-keepclassmembers class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
