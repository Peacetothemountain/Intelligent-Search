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


