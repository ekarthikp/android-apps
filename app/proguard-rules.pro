# Shrinks and optimises, but keeps names: the app's own crash reports stay readable, and nothing that is
# looked up by name (Shizuku's service, the AI library's native code) can break.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# Started by class name in Shizuku's own process
-keep class com.karthik.unicorn.UnicornFsService { *; }
-keep class com.karthik.unicorn.UnicornFsService$* { *; }
# Shell.kt looks up one of its private methods
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class * extends android.os.IInterface { *; }
-keep class * extends android.os.Binder { <init>(...); }

# Called from native code
-keep class com.google.ai.edge.litertlm.** { *; }
-keepclasseswithmembernames class * { native <methods>; }

-keep class me.zhanghai.android.libarchive.** { *; }

# Optional parts of the archive libraries that are not in the app
-dontwarn org.apache.commons.compress.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
-dontwarn org.tukaani.xz.**
-dontwarn org.slf4j.**
-dontwarn org.osgi.**
-dontwarn java.awt.**
-dontwarn javax.**
-keep class org.apache.commons.compress.archivers.** { *; }
-keep class org.apache.commons.compress.compressors.** { *; }
