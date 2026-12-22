-optimizationpasses 3
-allowaccessmodification
-repackageclasses 'o'
-overloadaggressively

-keep class com.custom.naveenflix.FilmApp { *; }
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.custom.naveenflix.MainActivity$HeroJsBridge { *; }
-keep class com.custom.naveenflix.MainActivity { *; }
-keep class com.custom.naveenflix.AuthActivity { *; }
-keep class com.custom.naveenflix.SearchActivity { *; }
-keep class com.custom.naveenflix.TopicActivity { *; }
-keep class com.custom.naveenflix.DetailActivity { *; }
-keep class com.custom.naveenflix.PlayerActivity { *; }
-keep class com.custom.naveenflix.DownloadsActivity { *; }
-keep class com.custom.naveenflix.MediaPlaybackService { *; }
-keep class com.custom.naveenflix.ApkFileProvider { *; }

-keep class * implements java.io.Serializable { *; }
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
