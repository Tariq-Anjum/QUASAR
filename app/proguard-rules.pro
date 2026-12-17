# Room and Compose ship their own consumer rules; nothing extra needed.

# Room entities and the Claude SDK use reflection.
-keep class dev.localnotes.data.** { *; }
-keep class com.anthropic.** { *; }
-dontwarn com.anthropic.**
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.slf4j.**
# Speech-to-text bridge called from native code.
-keep class dev.localnotes.voice.WhisperBridge { *; }
