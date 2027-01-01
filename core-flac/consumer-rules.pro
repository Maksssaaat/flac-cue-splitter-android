# Keep JNI entry points invoked from native code
-keepclasseswithmembernames class * {
    native <methods>;
}
-keep class com.flaccuesplitter.flac.NativeFlacBridge { *; }
-keep class com.flaccuesplitter.flac.FlacInspectResult { *; }
-keep class com.flaccuesplitter.flac.FlacCueSheetTrack { *; }
-keep class com.flaccuesplitter.flac.FlacCueSheetIndex { *; }
-keep class com.flaccuesplitter.flac.FlacPictureData { *; }
-keep class com.flaccuesplitter.flac.FlacTrackRequest { *; }
-keep class com.flaccuesplitter.flac.FlacTrackOutcome { *; }
-keep class com.flaccuesplitter.flac.NativeProgressCallback { *; }
