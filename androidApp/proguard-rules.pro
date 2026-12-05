# R8 merges these into classes that then fail verification, and scanning for cameras crashes.
-keep class io.ktor.network.sockets.** { *; }
