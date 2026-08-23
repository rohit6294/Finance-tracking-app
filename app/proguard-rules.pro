# Room generates code that references entity classes reflectively in places;
# keeping the entities and their members intact avoids surprises in release builds.
-keep class com.guptafinance.app.data.entity.** { *; }

# kotlinx.serialization: keep the generated serializers for the backup format,
# otherwise backup restore silently breaks only in release builds.
#
# Two packages are annotated @Serializable: data.entity (the tables, kept wholesale
# by the rule above) and data.backup (the file envelope). R8 does understand
# kotlinx.serialization natively, but this is the one code path where a subtle
# shrinker regression means an unrestorable backup discovered after a lost phone,
# so the rules are stated explicitly rather than assumed.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class com.guptafinance.app.data.backup.** {
    *** Companion;
}
-keepclasseswithmembers class com.guptafinance.app.data.backup.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class com.guptafinance.app.data.entity.** {
    *** Companion;
}
-keepclasseswithmembers class com.guptafinance.app.data.entity.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.guptafinance.app.data.backup.**$$serializer { *; }

# The notification listener and SMS receiver are instantiated by the system.
-keep class com.guptafinance.app.capture.PaymentNotificationListener { *; }
-keep class com.guptafinance.app.capture.SmsReceiver { *; }
