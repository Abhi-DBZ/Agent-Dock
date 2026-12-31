# termux.c looks its Java class up by name.
-keep class com.termux.terminal.JNI { *; }
# The speech engine reads these from native code, by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }
# Formats commons-compress could also read, with libraries that aren't here.
-dontwarn org.apache.commons.**
-dontwarn org.brotli.**
-dontwarn org.tukaani.**
-dontwarn com.github.luben.**
-dontwarn org.objectweb.asm.**
