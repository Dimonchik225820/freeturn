# Стектрейсы с номерами строк
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# JSch создаёт часть классов через рефлексию по именам
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn org.ietf.jgss.**
-dontwarn org.slf4j.**

# Ядро (gomobile): Go вызывает Java по именам классов и методов через Seq
-keep class com.freeturn.core.** { *; }
-keep class go.** { *; }

-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
