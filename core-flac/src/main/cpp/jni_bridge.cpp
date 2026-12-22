#include <jni.h>
#include "flac_engine.h"

#include <string>
#include <vector>

namespace {

std::string jstringToStd(JNIEnv* env, jstring s) {
    if (!s) return "";
    const char* chars = env->GetStringUTFChars(s, nullptr);
    if (!chars) return "";
    jsize len = env->GetStringUTFLength(s);
    std::string out(chars, static_cast<size_t>(len));
    env->ReleaseStringUTFChars(s, chars);
    return out;
}

jstring stdToJstring(JNIEnv* env, const std::string& s) {
    return env->NewStringUTF(s.c_str());
}

std::vector<std::pair<std::string, std::string>> readComments(
    JNIEnv* env,
    jobjectArray keys,
    jobjectArray values
) {
    std::vector<std::pair<std::string, std::string>> out;
    if (!keys || !values) return out;
    jsize n = std::min(env->GetArrayLength(keys), env->GetArrayLength(values));
    out.reserve(static_cast<size_t>(n));
    for (jsize i = 0; i < n; ++i) {
        auto k = static_cast<jstring>(env->GetObjectArrayElement(keys, i));
        auto v = static_cast<jstring>(env->GetObjectArrayElement(values, i));
        out.emplace_back(jstringToStd(env, k), jstringToStd(env, v));
        if (k) env->DeleteLocalRef(k);
        if (v) env->DeleteLocalRef(v);
    }
    return out;
}

jobject buildInspectResult(JNIEnv* env, const flaccue::InspectResult& r) {
    jclass resCls = env->FindClass("com/flaccuesplitter/flac/FlacInspectResult");
    jclass trackCls = env->FindClass("com/flaccuesplitter/flac/FlacCueSheetTrack");
    jclass idxCls = env->FindClass("com/flaccuesplitter/flac/FlacCueSheetIndex");
    jclass picCls = env->FindClass("com/flaccuesplitter/flac/FlacPictureData");
    jclass strCls = env->FindClass("java/lang/String");

    // Vorbis comment keys/values arrays
    jsize commentCount = static_cast<jsize>(r.vorbisComments.size());
    jobjectArray commentKeys = env->NewObjectArray(commentCount, strCls, nullptr);
    jobjectArray commentVals = env->NewObjectArray(commentCount, strCls, nullptr);
    for (jsize i = 0; i < commentCount; ++i) {
        jstring k = stdToJstring(env, r.vorbisComments[i].first);
        jstring v = stdToJstring(env, r.vorbisComments[i].second);
        env->SetObjectArrayElement(commentKeys, i, k);
        env->SetObjectArrayElement(commentVals, i, v);
        env->DeleteLocalRef(k);
        env->DeleteLocalRef(v);
    }

    // Embedded CUESHEET tracks
    jmethodID idxCtor = env->GetMethodID(idxCls, "<init>", "(IJ)V");
    jmethodID trackCtor = env->GetMethodID(
        trackCls, "<init>", "(IJLjava/lang/String;ZZ[Lcom/flaccuesplitter/flac/FlacCueSheetIndex;)V");
    jsize trackCount = static_cast<jsize>(r.cueTracks.size());
    jobjectArray cueTrackArr = env->NewObjectArray(trackCount, trackCls, nullptr);
    for (jsize i = 0; i < trackCount; ++i) {
        const auto& t = r.cueTracks[i];
        jsize idxCount = static_cast<jsize>(t.indices.size());
        jobjectArray idxArr = env->NewObjectArray(idxCount, idxCls, nullptr);
        for (jsize j = 0; j < idxCount; ++j) {
            jobject idxObj = env->NewObject(
                idxCls, idxCtor, t.indices[j].number, static_cast<jlong>(t.indices[j].offsetSamples));
            env->SetObjectArrayElement(idxArr, j, idxObj);
            env->DeleteLocalRef(idxObj);
        }
        jstring isrc = stdToJstring(env, t.isrc);
        jobject trkObj = env->NewObject(
            trackCls,
            trackCtor,
            t.number,
            static_cast<jlong>(t.offsetSamples),
            isrc,
            static_cast<jboolean>(t.isAudio),
            static_cast<jboolean>(t.preEmphasis),
            idxArr
        );
        env->SetObjectArrayElement(cueTrackArr, i, trkObj);
        env->DeleteLocalRef(isrc);
        env->DeleteLocalRef(idxArr);
        env->DeleteLocalRef(trkObj);
    }

    // Embedded Picture
    jobject picObj = nullptr;
    if (r.picture.present && !r.picture.data.empty()) {
        jmethodID picCtor = env->GetMethodID(
            picCls, "<init>", "(ILjava/lang/String;Ljava/lang/String;IIII[B)V");
        jstring mime = stdToJstring(env, r.picture.mimeType);
        jstring desc = stdToJstring(env, r.picture.description);
        jbyteArray data = env->NewByteArray(static_cast<jsize>(r.picture.data.size()));
        env->SetByteArrayRegion(
            data, 0, static_cast<jsize>(r.picture.data.size()),
            reinterpret_cast<const jbyte*>(r.picture.data.data()));
        picObj = env->NewObject(
            picCls, picCtor,
            r.picture.pictureType, mime, desc,
            r.picture.width, r.picture.height, r.picture.depth, r.picture.colors, data
        );
        env->DeleteLocalRef(mime);
        env->DeleteLocalRef(desc);
        env->DeleteLocalRef(data);
    }

    jmethodID resCtor = env->GetMethodID(
        resCls,
        "<init>",
        "(ZILjava/lang/String;IIIJLjava/lang/String;"
        "[Ljava/lang/String;[Ljava/lang/String;"
        "ZLjava/lang/String;JZ[Lcom/flaccuesplitter/flac/FlacCueSheetTrack;"
        "Lcom/flaccuesplitter/flac/FlacPictureData;)V"
    );

    jstring errMsg = stdToJstring(env, r.errorMessage);
    jstring md5 = stdToJstring(env, r.md5Hex);
    jstring cat = stdToJstring(env, r.cueMediaCatalogNumber);

    jobject resultObj = env->NewObject(
        resCls, resCtor,
        static_cast<jboolean>(r.ok),
        static_cast<jint>(r.errorCode),
        errMsg,
        r.sampleRate,
        r.channels,
        r.bitsPerSample,
        static_cast<jlong>(r.totalSamples),
        md5,
        commentKeys,
        commentVals,
        static_cast<jboolean>(r.hasEmbeddedCueSheet),
        cat,
        static_cast<jlong>(r.cueLeadInSamples),
        static_cast<jboolean>(r.cueIsCompactDisc),
        cueTrackArr,
        picObj
    );

    env->DeleteLocalRef(errMsg);
    env->DeleteLocalRef(md5);
    env->DeleteLocalRef(cat);
    env->DeleteLocalRef(commentKeys);
    env->DeleteLocalRef(commentVals);
    env->DeleteLocalRef(cueTrackArr);
    if (picObj) env->DeleteLocalRef(picObj);
    return resultObj;
}

flaccue::PictureInfo readPictureObject(JNIEnv* env, jobject picObj) {
    flaccue::PictureInfo info;
    if (!picObj) return info;
    jclass picCls = env->GetObjectClass(picObj);
    jfieldID fType = env->GetFieldID(picCls, "pictureType", "I");
    jfieldID fMime = env->GetFieldID(picCls, "mimeType", "Ljava/lang/String;");
    jfieldID fDesc = env->GetFieldID(picCls, "description", "Ljava/lang/String;");
    jfieldID fW = env->GetFieldID(picCls, "width", "I");
    jfieldID fH = env->GetFieldID(picCls, "height", "I");
    jfieldID fD = env->GetFieldID(picCls, "depth", "I");
    jfieldID fC = env->GetFieldID(picCls, "colors", "I");
    jfieldID fData = env->GetFieldID(picCls, "data", "[B");

    auto jData = static_cast<jbyteArray>(env->GetObjectField(picObj, fData));
    if (!jData) return info;
    jsize len = env->GetArrayLength(jData);
    if (len <= 0) {
        env->DeleteLocalRef(jData);
        return info;
    }

    info.present = true;
    info.pictureType = env->GetIntField(picObj, fType);
    auto jMime = static_cast<jstring>(env->GetObjectField(picObj, fMime));
    auto jDesc = static_cast<jstring>(env->GetObjectField(picObj, fDesc));
    info.mimeType = jstringToStd(env, jMime);
    info.description = jstringToStd(env, jDesc);
    info.width = env->GetIntField(picObj, fW);
    info.height = env->GetIntField(picObj, fH);
    info.depth = env->GetIntField(picObj, fD);
    info.colors = env->GetIntField(picObj, fC);

    info.data.resize(static_cast<size_t>(len));
    env->GetByteArrayRegion(jData, 0, len, reinterpret_cast<jbyte*>(info.data.data()));

    if (jMime) env->DeleteLocalRef(jMime);
    if (jDesc) env->DeleteLocalRef(jDesc);
    env->DeleteLocalRef(jData);
    env->DeleteLocalRef(picCls);
    return info;
}

} // namespace

extern "C" {

JNIEXPORT jobject JNICALL
Java_com_flaccuesplitter_flac_NativeFlacBridge_nativeInspect(
    JNIEnv* env,
    jobject /*thiz*/,
    jint inputFd,
    jstring inputPath
) {
    flaccue::InspectResult r = flaccue::inspectFlac(
        static_cast<int>(inputFd), jstringToStd(env, inputPath));
    return buildInspectResult(env, r);
}

JNIEXPORT jobjectArray JNICALL
Java_com_flaccuesplitter_flac_NativeFlacBridge_nativeSplitTracks(
    JNIEnv* env,
    jobject /*thiz*/,
    jint inputFd,
    jstring inputPath,
    jobjectArray trackRequestsArr,
    jobject progressCallback
) {
    jclass outcomeCls = env->FindClass("com/flaccuesplitter/flac/FlacTrackOutcome");
    jmethodID outcomeCtor = env->GetMethodID(outcomeCls, "<init>", "(IZILjava/lang/String;JJ)V");

    if (!trackRequestsArr) {
        return env->NewObjectArray(0, outcomeCls, nullptr);
    }

    jclass reqCls = env->FindClass("com/flaccuesplitter/flac/FlacTrackRequest");
    jfieldID fTrackIndex = env->GetFieldID(reqCls, "trackIndex", "I");
    jfieldID fStart = env->GetFieldID(reqCls, "startSample", "J");
    jfieldID fEnd = env->GetFieldID(reqCls, "endSample", "J");
    jfieldID fOutFd = env->GetFieldID(reqCls, "outputFd", "I");
    jfieldID fOutPath = env->GetFieldID(reqCls, "outputPath", "Ljava/lang/String;");
    jfieldID fLevel = env->GetFieldID(reqCls, "compressionLevel", "I");
    jfieldID fKeys = env->GetFieldID(reqCls, "commentKeys", "[Ljava/lang/String;");
    jfieldID fVals = env->GetFieldID(reqCls, "commentValues", "[Ljava/lang/String;");
    jfieldID fPic = env->GetFieldID(reqCls, "picture", "Lcom/flaccuesplitter/flac/FlacPictureData;");

    jsize count = env->GetArrayLength(trackRequestsArr);
    std::vector<flaccue::TrackRequest> requests;
    requests.reserve(static_cast<size_t>(count));

    for (jsize i = 0; i < count; ++i) {
        jobject reqObj = env->GetObjectArrayElement(trackRequestsArr, i);
        flaccue::TrackRequest req;
        req.trackIndex = env->GetIntField(reqObj, fTrackIndex);
        req.startSample = static_cast<int64_t>(env->GetLongField(reqObj, fStart));
        req.endSample = static_cast<int64_t>(env->GetLongField(reqObj, fEnd));
        req.outputFd = env->GetIntField(reqObj, fOutFd);
        auto jOutPath = static_cast<jstring>(env->GetObjectField(reqObj, fOutPath));
        req.outputPath = jstringToStd(env, jOutPath);
        req.compressionLevel = env->GetIntField(reqObj, fLevel);

        auto jKeys = static_cast<jobjectArray>(env->GetObjectField(reqObj, fKeys));
        auto jVals = static_cast<jobjectArray>(env->GetObjectField(reqObj, fVals));
        req.vorbisComments = readComments(env, jKeys, jVals);

        jobject jPic = env->GetObjectField(reqObj, fPic);
        req.picture = readPictureObject(env, jPic);

        if (jOutPath) env->DeleteLocalRef(jOutPath);
        if (jKeys) env->DeleteLocalRef(jKeys);
        if (jVals) env->DeleteLocalRef(jVals);
        if (jPic) env->DeleteLocalRef(jPic);
        env->DeleteLocalRef(reqObj);
        requests.push_back(std::move(req));
    }

    jmethodID cbMethod = nullptr;
    if (progressCallback) {
        jclass cbCls = env->GetObjectClass(progressCallback);
        cbMethod = env->GetMethodID(cbCls, "onProgress", "(JJI)Z");
        env->DeleteLocalRef(cbCls);
    }

    flaccue::ProgressCallback cb = nullptr;
    if (progressCallback && cbMethod) {
        cb = [env, progressCallback, cbMethod](int64_t cur, int64_t total, int trkIdx) -> bool {
            jboolean keepGoing = env->CallBooleanMethod(
                progressCallback, cbMethod, static_cast<jlong>(cur), static_cast<jlong>(total), trkIdx);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                return false;
            }
            return keepGoing != JNI_FALSE;
        };
    }

    auto outcomes = flaccue::splitFlacTracks(
        static_cast<int>(inputFd),
        jstringToStd(env, inputPath),
        requests,
        cb
    );

    jobjectArray outArr = env->NewObjectArray(static_cast<jsize>(outcomes.size()), outcomeCls, nullptr);
    for (jsize i = 0; i < static_cast<jsize>(outcomes.size()); ++i) {
        const auto& o = outcomes[i];
        jstring msg = stdToJstring(env, o.errorMessage);
        jobject obj = env->NewObject(
            outcomeCls, outcomeCtor,
            o.trackIndex,
            static_cast<jboolean>(o.ok),
            static_cast<jint>(o.errorCode),
            msg,
            static_cast<jlong>(o.samplesWritten),
            static_cast<jlong>(o.bytesWritten)
        );
        env->SetObjectArrayElement(outArr, i, obj);
        env->DeleteLocalRef(msg);
        env->DeleteLocalRef(obj);
    }
    return outArr;
}

JNIEXPORT jstring JNICALL
Java_com_flaccuesplitter_flac_NativeFlacBridge_nativeGenerateTestFlac(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring outputPath,
    jint sampleRate,
    jint channels,
    jint bitsPerSample,
    jlong totalSamples,
    jint compressionLevel,
    jobjectArray commentKeys,
    jobjectArray commentValues,
    jobject pictureObj,
    jlongArray cueTrackOffsets
) {
    std::string outPath = jstringToStd(env, outputPath);
    auto comments = readComments(env, commentKeys, commentValues);
    auto picture = readPictureObject(env, pictureObj);

    std::vector<flaccue::CueTrackInfo> cueTracks;
    if (cueTrackOffsets) {
        jsize n = env->GetArrayLength(cueTrackOffsets);
        std::vector<jlong> offsets(static_cast<size_t>(n));
        env->GetLongArrayRegion(cueTrackOffsets, 0, n, offsets.data());
        for (jsize i = 0; i < n; ++i) {
            flaccue::CueTrackInfo t;
            t.number = i + 1;
            t.offsetSamples = static_cast<int64_t>(offsets[i]);
            t.isrc = "USABC250000" + std::to_string((i + 1) % 10);
            t.isAudio = true;
            t.indices.push_back(flaccue::CueIndexInfo{1, 0});
            cueTracks.push_back(std::move(t));
        }
    }

    std::string err;
    bool ok = flaccue::generateTestFlac(
        outPath, sampleRate, channels, bitsPerSample,
        static_cast<int64_t>(totalSamples), compressionLevel,
        comments, picture, cueTracks, err
    );
    return ok ? nullptr : stdToJstring(env, err);
}

JNIEXPORT jstring JNICALL
Java_com_flaccuesplitter_flac_NativeFlacBridge_nativeVerifyConcatenatedPcmEqual(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring originalPath,
    jobjectArray trackPaths
) {
    std::string orig = jstringToStd(env, originalPath);
    std::vector<std::string> paths;
    if (trackPaths) {
        jsize n = env->GetArrayLength(trackPaths);
        paths.reserve(static_cast<size_t>(n));
        for (jsize i = 0; i < n; ++i) {
            auto jP = static_cast<jstring>(env->GetObjectArrayElement(trackPaths, i));
            paths.push_back(jstringToStd(env, jP));
            if (jP) env->DeleteLocalRef(jP);
        }
    }
    std::string err = flaccue::verifyConcatenatedPcmEqual(orig, paths);
    return err.empty() ? nullptr : stdToJstring(env, err);
}

} // extern "C"
