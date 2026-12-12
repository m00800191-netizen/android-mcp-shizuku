# Shizuku talks to the manager app through a ContentProvider and reflection-free
# binder wrappers; keep the API entry points so R8 cannot rename them.
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
