# Room, Compose, Coroutines, and AGP's native-method default rules cover what this app uses.
# WhisperBridge only exposes external native methods (no JNI callbacks into Kotlin), which
# proguard-android-optimize.txt already preserves via -keepclasseswithmembernames ... native <methods>.
