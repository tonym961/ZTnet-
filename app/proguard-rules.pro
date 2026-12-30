# kotlinx.serialization e OkHttp portano gia' le proprie regole nelle librerie.
# Qui solo i provider TLS opzionali di OkHttp, assenti su Android.
-dontwarn org.bouncycastle.jsse.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
