# Room: keep generated database implementations and entities' constructors.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class * { *; }
-dontwarn org.jetbrains.annotations.**
