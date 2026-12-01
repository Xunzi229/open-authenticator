# Keep manifest entry activities
-keep class app.openauthenticator.android.MainActivity { *; }
-keep class app.openauthenticator.android.PortraitScanActivity { *; }

# BouncyCastle: VaultCodec uses Argon2BytesGenerator / Argon2Parameters directly.
# Suppress warnings for optional JCA/JNDI/OSGi classes not present on Android.
-keep class org.bouncycastle.crypto.generators.Argon2BytesGenerator { *; }
-keep class org.bouncycastle.crypto.params.Argon2Parameters** { *; }
-dontwarn org.bouncycastle.**

# OkHttp / Okio optional JVM/platform dependencies
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.codehaus.mojo.animal_sniffer.**

# ZXing embedded scanner
-keep class com.journeyapps.barcodescanner.** { *; }
-dontwarn com.google.zxing.**
