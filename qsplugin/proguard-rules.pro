# The host (engine PluginHost) creates this class by name.
-keep class com.thunder.qs.PluginEntry { public <init>(); }

# Engine classes come from framework.jar at run time.
-dontwarn com.thunder.glass.**

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-dontwarn kotlin.**
