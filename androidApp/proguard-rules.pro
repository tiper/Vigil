# R8 merges these into classes that then fail verification, and scanning for cameras crashes.
-keep class io.ktor.network.sockets.** { *; }

# kotlinx-datetime 0.9's TimeZone.toString names its zone rules provider, which Android doesn't have. Vigil never prints a time zone.
-dontwarn java.time.zone.ZoneRulesProvider
