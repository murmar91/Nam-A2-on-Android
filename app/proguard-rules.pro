# I metodi "external" sono chiamati via JNI per nome: non vanno rinominati né rimossi.
-keep class org.nama2.android.NativeEngine { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Ponte JavaScript della finestra TONE3000: i metodi sono chiamati dalla pagina per nome.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# NewPipeExtractor (basi da YouTube): regole del progetto NewPipe
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keep class org.mozilla.javascript.* { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.javascript.engine.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
-keep class javax.script.** { *; }
-dontwarn javax.script.**
-keep class jdk.dynalink.** { *; }
-dontwarn jdk.dynalink.**
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
-dontwarn com.google.protobuf.**
