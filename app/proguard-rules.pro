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

# ----- XML Pull Parser -----
# XmlPullParserFactory.newInstance() 通过 META-INF/services 或反射查找实现类。
# R8 会把「没有直接被引用」的 service provider 当成死代码删掉，
# 运行时 newInstance() 抛 XmlPullParserException / ClassNotFound。
# 这是 release 包最容易出问题的地方之一。
-keep class org.xmlpull.** { *; }
-keep class net.sf.kxml.** { *; }
-keepclassmembers class org.xmlpull.** { *; }
-dontwarn org.xmlpull.**
-dontwarn net.sf.kxml.**

# ----- Coil -----
# Coil 用反射构造 ImageLoader 与部分 fetcher
-keep class coil.** { *; }
-keepclassmembers class coil.** { *; }
-dontwarn coil.**

# ----- Compose 运行时 -----
# Compose 通过反射查找 Composable 相关的元数据
-keepclassmembers class androidx.compose.** { *; }
-dontwarn androidx.compose.**

# ----- Room 生成类 -----
-keep class top.literpan.app.data.local.*_Impl { *; }
-keepclassmembers class top.literpan.app.data.local.** { *; }
