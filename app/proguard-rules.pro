# JNI: native symbols are bound by class + method name (Java_com_tracknest_app_EngineBridge_*).
-keep class com.tracknest.app.EngineBridge { *; }
-keepclasseswithmembernames class * { native <methods>; }
