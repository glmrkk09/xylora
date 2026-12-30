# Xylora ships without minification (isMinifyEnabled = false) so no obfuscation rules are required.
# These rules stay in place for anyone who enables R8.
-keep class com.xylora.app.** { *; }
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.chromium.net.** { *; }
-keep class androidx.media3.** { *; }
-keep class kotlinx.serialization.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn javax.annotation.**
-keep class com.metrolist.innertubex.** { *; }
