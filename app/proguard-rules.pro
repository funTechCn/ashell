# JSch is pure Java and is referenced directly. Keep its optional reflection targets.
-keep class com.jcraft.jsch.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn org.newsclub.**
-dontwarn com.jcraft.jzlib.**
