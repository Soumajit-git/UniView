# UniView R8 Full Mode ProGuard Rules
# Output merged R8 configuration for audit verification
-printconfiguration build/outputs/logs/configuration.txt

# ---------------------------------------------------------------------------
# 1. Apache POI, XMLBeans & OOXML Schema Factories (narrow, reflection-safe)
# ---------------------------------------------------------------------------
# XMLBeans TypeSystemHolder & schema type loaders resolved via Class.forName(...)
-keep class **TypeSystemHolder {
    public static final *** typeSystem;
    *;
}
-keep class org.apache.xmlbeans.impl.schema.SchemaTypeLoader* { *; }
-keep class org.apache.xmlbeans.impl.schema.SchemaTypeSystem* { *; }
-keep class org.apache.poi.schemas.**$Factory { *; }
-keep class org.openxmlformats.schemas.**$Factory { *; }

# POI Factory entry points & ServiceLoader-backed providers
-keep class org.apache.poi.ss.usermodel.WorkbookFactory { public static *; }
-keep class org.apache.poi.sl.usermodel.SlideShowFactory { public static *; }
-keep class org.apache.poi.extractor.ExtractorFactory* { public static *; }
-keep class org.apache.poi.ooxml.extractor.ExtractorFactory* { public static *; }

# POILogFactory instantiates POILogger implementations via Class.forName(...)
-keep class org.apache.poi.util.NullLogger {
    public <init>();
}
-keep class * implements org.apache.poi.util.POILogger {
    public <init>(...);
}

# HSSF RecordFactory & Escher reflective constructors/methods/fields (only for retained classes)
-keepclassmembers class * extends org.apache.poi.hssf.record.Record {
    public static final short sid;
    public <init>(org.apache.poi.hssf.record.RecordInputStream);
    static *** create(org.apache.poi.hssf.record.RecordInputStream);
}
-keepclassmembers class * extends org.apache.poi.ddf.EscherRecord {
    public <init>();
}

# Desktop-Java APIs referenced in unused POI branches that do not execute on Android
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn javax.xml.stream.**
-dontwarn org.apache.log4j.**
-dontwarn org.apache.logging.log4j.**
-dontwarn org.apache.commons.logging.**
-dontwarn org.apache.xerces.**
-dontwarn org.apache.xmlbeans.**
-dontwarn org.openxmlformats.schemas.**
-dontwarn org.apache.poi.schemas.**
-dontwarn org.apache.poi.ooxml.**
-dontwarn org.apache.poi.extractor.**
-dontwarn org.apache.poi.sl.usermodel.SlideShowFactory
-dontwarn sun.misc.**
-dontwarn com.sun.**

# ---------------------------------------------------------------------------
# 2. Document Parser Models, Kotlin Metadata & Serialization Safety
# ---------------------------------------------------------------------------
# Preserve Kotlin runtime metadata annotation class (enums values()/valueOf() &
# Parcelable CREATOR are already preserved by proguard-android-optimize.txt)
-keep class kotlin.Metadata { *; }

# Preserve model classes/fields only if explicitly annotated with @Keep
# (UniView parsers & DataStore repository use direct Kotlin/org.json access)
-keepnames class com.example.uniview.model.RecentDocument
-keepnames class com.example.uniview.model.DocumentFormat
-keepnames class com.example.uniview.model.RenderedDocument
-keepnames class com.example.uniview.model.RenderedDocument$*
