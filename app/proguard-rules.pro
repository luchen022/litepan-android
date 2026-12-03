# ----- Kotlin / Coroutines -----
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }
-dontwarn kotlinx.coroutines.**

# ----- Moshi -----
# Moshi 用反射读 @Json 注解，DTO 必须保留
-keep class top.literpan.app.data.remote.** { *; }
-keep @com.squareup.moshi.JsonClass class * { *; }
-keepclassmembers class * {
    @com.squareup.moshi.Json <fields>;
}
-keepclasseswithmembers class * {
    @com.squareup.moshi.Json <fields>;
}
-dontwarn com.squareup.moshi.**

# KotlinJsonAdapterFactory 依赖 Kotlin 元数据读取构造参数，必须保留，
# 否则 release 包在解析 115 响应时会抛 IllegalArgumentException
-keep class kotlin.Metadata { *; }
-keepclassmembers class kotlin.Metadata {
    public <methods>;
}
-keep class **$WhenMappings { *; }
-keepclassmembers class **$WhenMappings {
    <fields>;
}

# Moshi 的 Kotlin 反射适配器需要保留泛型签名
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes InnerClasses
-keepattributes EnclosingMethod

# ----- OkHttp -----
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**

# ----- Room -----
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-dontwarn androidx.room.paging.**

# ----- Media3 / ExoPlayer -----
-dontwarn androidx.media3.**

# ----- Coil -----
-dontwarn coil.**

# ----- 通用 -----
# 保留行号便于排查线上问题
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
