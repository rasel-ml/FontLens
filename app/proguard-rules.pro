# Gson reflects over these classes (settings JSON + font cache JSON).
-keep class app.mrm.fontlens.data.** { *; }
-keepclassmembers class app.mrm.fontlens.data.** { <init>(...); }
-keepattributes Signature
-keepattributes *Annotation*
# Gson TypeToken generic signatures
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken
