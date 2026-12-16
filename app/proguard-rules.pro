# Room, Compose and AndroidX ship consumer rules. Only the billing core needs a small
# keep rule because it is loaded reflectively in some integration setups (CLI/service mode).
-keep class com.farsitel.bazaar.core.crypto.** { *; }
-keep class com.farsitel.bazaar.core.model.** { *; }
-keep class com.farsitel.bazaar.core.json.** { *; }
-keep class com.farsitel.bazaar.core.ledger.** { *; }
-keep class com.farsitel.bazaar.core.simulation.** { *; }

# Keep line numbers for readable stack traces from crash reports.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
