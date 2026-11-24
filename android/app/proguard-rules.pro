# AyuRust release rules.
# UniFFI/JNA reach native code reflectively, so keep their classes and the
# generated binding entry points.
-keep class uniffi.** { *; }
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { public *; }
# JNA contains desktop AWT/COM code paths that do not exist on Android. They are
# never reached by Native.load on Android, but R8 still resolves references.
-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn java.beans.**
# Keep record types used across the FFI boundary.
-keep class com.ayurust.data.bridge.** { *; }
