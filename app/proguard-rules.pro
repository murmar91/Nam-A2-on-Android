# I metodi "external" sono chiamati via JNI per nome: non vanno rinominati né rimossi.
-keep class org.nama2.android.NativeEngine { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Ponte JavaScript della finestra TONE3000: i metodi sono chiamati dalla pagina per nome.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
