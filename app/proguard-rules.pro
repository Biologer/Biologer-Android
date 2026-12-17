# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in C:\Users\brjovanovic\AppData\Local\Android\Sdk/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Add any project specific keep options here:

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

###############################################
# Debuging code
###############################################

# Uncomment this to preserve the line number information for
# debugging stack traces.
-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
-renamesourcefileattribute SourceFile

###############################################
# Biologer app
###############################################
# Keep Jackson JSON request/response models (accessed via reflection)
-keep class org.biologer.biologer.network.json.** { *; }

# Keep ObjectBox @Entity classes and generated Cursor/MyObjectBox metadata
-keep class org.biologer.biologer.sql.** { *; }

# =================================================================================
# Jackson (Retrofit & OkHttp ship their own embedded R8 consumer rules)
# =================================================================================
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keep class com.fasterxml.jackson.databind.ext.** { *; }
-keep class * implements com.fasterxml.jackson.databind.JsonDeserializer { *; }
-keep class * implements com.fasterxml.jackson.databind.JsonSerializer { *; }
-keep class * implements com.fasterxml.jackson.databind.InjectableValues { *; }

# =================================================================================
# ProGuard/R8 rules for proj4j and jts-core on Android
# =================================================================================
# Proj4j Registry instantiates projection classes via Class.forName().
-keep class org.locationtech.proj4j.proj.* {
    <init>(...);
}

# Ignore warnings for desktop Java classes referenced by jts-core / proj4j / Jackson
-dontwarn org.locationtech.jts.**
-dontwarn org.locationtech.proj4j.**
-dontwarn java.awt.**
-dontwarn java.beans.ConstructorProperties
-dontwarn java.beans.Transient