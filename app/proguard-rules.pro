# Ktor server pulls JMX and SLF4J classes that do not exist on Android.
-dontwarn java.lang.management.**
-dontwarn org.slf4j.**
