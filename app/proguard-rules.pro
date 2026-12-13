# Shrinking rules for the release build (R8). Each library that is reached by reflection or
# from native code is kept whole; everything else is shrunk and renamed.

# Ferrostar's Rust core is called through JNA and uniffi.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class uniffi.** { *; }
-keep class com.stadiamaps.ferrostar.** { *; }
-dontwarn java.awt.**

# kotlinx.serialization (the Supabase rows and realtime messages).
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class ** { kotlinx.serialization.KSerializer serializer(...); }
-keep class com.example.regroup.core.**$$serializer { *; }

# Ktor and Supabase load engines and plugins by name.
-keep class io.ktor.** { *; }
-keep class io.github.jan.supabase.** { *; }
-dontwarn org.slf4j.**
-dontwarn io.ktor.**

# MapViewHost.kt reads MapView's renderer to free a map's Vulkan surface when it leaves the screen.
-keepclassmembers class org.maplibre.android.maps.MapView { org.maplibre.android.maps.renderer.MapRenderer mapRenderer; }
