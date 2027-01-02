# R8 merges these into classes that then fail verification, and scanning for cameras crashes.
-keep class io.ktor.network.sockets.** { *; }

# kotlinx-datetime 0.9's TimeZone.toString names its zone rules provider, which Android doesn't have. Vigil never prints a time zone.
-dontwarn java.time.zone.ZoneRulesProvider

# Logs and error reports name Vigil's failures and stream kinds by class, which R8 would rename to a, b, c.
-keepnames class io.github.tiper.vigil.** extends java.lang.Throwable
-keepnames class io.github.tiper.vigil.domain.model.StreamSource$*
