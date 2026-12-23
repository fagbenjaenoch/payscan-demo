# LiteRT (TensorFlow Lite Edge) JNI & Model bindings
-keep class com.google.ai.edge.litert.** { *; }

# Keep native JNI method declarations
-keepclasseswithmembernames class * {
    native <methods>;
}

# ML Kit Text Recognition
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text_common.** { *; }

# Preserve app data models and classifier components
-keep class com.fagbenjaenoch.payscandemo.** { *; }

# AndroidX Room Database (reflection lookup for generated _Impl classes)
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class androidx.room.Room { *; }
-dontwarn androidx.room.paging.**

# AndroidX WorkManager & WorkDatabase (reflection lookup during App Startup)
-keep class androidx.work.impl.WorkDatabase_Impl {
    <init>();
}
-keep class * extends androidx.work.impl.WorkDatabase {
    <init>();
}
-keep class androidx.work.** { *; }
-keep class * extends androidx.work.Worker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}

# AndroidX Startup Initializers
-keep class * implements androidx.startup.Initializer {
    <init>();
}
