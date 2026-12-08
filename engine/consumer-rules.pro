# JNI keep rules for apps using :engine (Plan 8). The C side binds by name, so R8 must not rename, merge or drop:

# jni_core.c, jni_script.c, jni_ra.c: Java_com_kirbyletsgo_snesduo_engine_<Class>_<method>.
-keep class com.kirbyletsgo.snesduo.engine.NativeCore { *; }
-keep class com.kirbyletsgo.snesduo.engine.NativeScript { *; }
-keep class com.kirbyletsgo.snesduo.engine.NativeRa { *; }

# jni_ra.c FN(init): GetMethodID(GetObjectClass(listener), "onRequest" / "onEvent" / "onLog", ...). Nothing in
# Kotlin calls them, so without these R8 drops or renames them on the implementing class.
-keep interface com.kirbyletsgo.snesduo.engine.NativeRa$Listener { *; }
-keepclassmembers class * implements com.kirbyletsgo.snesduo.engine.NativeRa$Listener {
    public boolean onRequest(int, java.lang.String, java.lang.String, java.lang.String);
    public void onEvent(int, int, int, int, java.lang.String, java.lang.String, java.lang.String);
    public void onLog(java.lang.String);
}
