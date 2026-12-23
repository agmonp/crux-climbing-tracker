# MediaPipe's native code finds its Java classes by name, and protobuf and Flogger
# (both inside it) look up fields and stack frames by name.
-keep class com.google.mediapipe.** { *; }
-keep class com.google.common.flogger.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
-dontwarn com.google.mediapipe.**
-dontwarn com.google.common.flogger.**
-dontwarn com.google.auto.value.**
-dontwarn javax.lang.model.**
