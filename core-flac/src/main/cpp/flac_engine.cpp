#include "flac_engine.h"

#include <FLAC/format.h>
#include <FLAC/metadata.h>
#include <FLAC/stream_decoder.h>
#include <FLAC/stream_encoder.h>

#include <algorithm>
#include <cerrno>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <memory>
#include <sstream>
#include <sys/stat.h>
#include <unistd.h>

namespace flaccue {

namespace {

std::string bytesToHex(const FLAC__byte* data, size_t len) {
    static const char* kHex = "0123456789abcdef";
    std::string out;
    out.reserve(len * 2);
    for (size_t i = 0; i < len; ++i) {
        out.push_back(kHex[(data[i] >> 4) & 0x0F]);
        out.push_back(kHex[data[i] & 0x0F]);
    }
    return out;
}

FILE* openInputFile(int inputFd, const std::string& inputPath, std::string& errorOut) {
    if (inputFd >= 0) {
        int dupFd = ::dup(inputFd);
        if (dupFd < 0) {
            errorOut = std::string("Failed to duplicate input fd: ") + std::strerror(errno);
            return nullptr;
        }
        ::lseek(dupFd, 0, SEEK_SET);
        FILE* f = ::fdopen(dupFd, "rb");
        if (!f) {
            errorOut = std::string("fdopen failed for input: ") + std::strerror(errno);
            ::close(dupFd);
            return nullptr;
        }
        return f;
    }
    if (inputPath.empty()) {
        errorOut = "No input fd or path provided";
        return nullptr;
    }
    FILE* f = std::fopen(inputPath.c_str(), "rb");
    if (!f) {
        errorOut = std::string("Failed to open input file: ") + std::strerror(errno);
        return nullptr;
    }
    return f;
}

int openOutputFd(const TrackRequest& req, ErrorCode& errCode, std::string& errorOut) {
    if (req.outputFd >= 0) {
        int dupFd = ::dup(req.outputFd);
        if (dupFd < 0) {
            errCode = ErrorCode::IO_ERROR;
            errorOut = std::string("Failed to duplicate output fd: ") + std::strerror(errno);
            return -1;
        }
        ::lseek(dupFd, 0, SEEK_SET);
        if (::ftruncate(dupFd, 0) != 0 && errno != EINVAL && errno != ESPIPE) {
            errCode = (errno == ENOSPC) ? ErrorCode::DISK_FULL : ErrorCode::IO_ERROR;
            errorOut = std::string("Failed to truncate output fd: ") + std::strerror(errno);
            ::close(dupFd);
            return -1;
        }
        return dupFd;
    }
    if (req.outputPath.empty()) {
        errCode = ErrorCode::INVALID_ARGS;
        errorOut = "No output fd or path provided";
        return -1;
    }
    int fd = ::open(req.outputPath.c_str(), O_RDWR | O_CREAT | O_TRUNC, 0644);
    if (fd < 0) {
        errCode = (errno == ENOSPC) ? ErrorCode::DISK_FULL : ErrorCode::IO_ERROR;
        errorOut = std::string("Failed to open output file: ") + std::strerror(errno);
        return -1;
    }
    return fd;
}

std::string decoderErrorStatusToString(FLAC__StreamDecoderErrorStatus status) {
    switch (status) {
        case FLAC__STREAM_DECODER_ERROR_STATUS_LOST_SYNC:
            return "Lost sync in FLAC stream";
        case FLAC__STREAM_DECODER_ERROR_STATUS_BAD_HEADER:
            return "Bad FLAC frame header";
        case FLAC__STREAM_DECODER_ERROR_STATUS_FRAME_CRC_MISMATCH:
            return "FLAC frame CRC mismatch";
        case FLAC__STREAM_DECODER_ERROR_STATUS_UNPARSEABLE_STREAM:
            return "Unparseable FLAC stream";
        case FLAC__STREAM_DECODER_ERROR_STATUS_BAD_METADATA:
            return "Bad FLAC metadata block";
        default:
            return "FLAC decode error";
    }
}

struct InspectContext {
    InspectResult* result = nullptr;
    bool sawStreamInfo = false;
    bool sawError = false;
    std::string errorMessage;
};

FLAC__StreamDecoderWriteStatus inspectWriteCb(
    const FLAC__StreamDecoder*,
    const FLAC__Frame*,
    const FLAC__int32* const[],
    void*
) {
    return FLAC__STREAM_DECODER_WRITE_STATUS_CONTINUE;
}

void inspectMetadataCb(
    const FLAC__StreamDecoder*,
    const FLAC__StreamMetadata* metadata,
    void* clientData
) {
    auto* ctx = static_cast<InspectContext*>(clientData);
    auto* res = ctx->result;

    switch (metadata->type) {
        case FLAC__METADATA_TYPE_STREAMINFO: {
            const auto& si = metadata->data.stream_info;
            res->sampleRate = static_cast<int>(si.sample_rate);
            res->channels = static_cast<int>(si.channels);
            res->bitsPerSample = static_cast<int>(si.bits_per_sample);
            res->totalSamples = static_cast<int64_t>(si.total_samples);
            res->md5Hex = bytesToHex(si.md5sum, 16);
            ctx->sawStreamInfo = true;
            break;
        }
        case FLAC__METADATA_TYPE_VORBIS_COMMENT: {
            const auto& vc = metadata->data.vorbis_comment;
            for (FLAC__uint32 i = 0; i < vc.num_comments; ++i) {
                const char* entry = reinterpret_cast<const char*>(vc.comments[i].entry);
                FLAC__uint32 len = vc.comments[i].length;
                if (!entry || len == 0) continue;
                std::string s(entry, len);
                size_t eq = s.find('=');
                if (eq != std::string::npos && eq > 0) {
                    res->vorbisComments.emplace_back(s.substr(0, eq), s.substr(eq + 1));
                }
            }
            break;
        }
        case FLAC__METADATA_TYPE_CUESHEET: {
            const auto& cs = metadata->data.cue_sheet;
            res->hasEmbeddedCueSheet = true;
            res->cueMediaCatalogNumber = cs.media_catalog_number;
            res->cueLeadInSamples = static_cast<int64_t>(cs.lead_in);
            res->cueIsCompactDisc = cs.is_cd != 0;
            res->cueTracks.clear();
            for (FLAC__uint32 i = 0; i < cs.num_tracks; ++i) {
                const auto& t = cs.tracks[i];
                CueTrackInfo info;
                info.number = static_cast<int>(t.number);
                info.offsetSamples = static_cast<int64_t>(t.offset);
                info.isrc = t.isrc;
                info.isAudio = (t.type == 0);
                info.preEmphasis = (t.pre_emphasis != 0);
                for (FLAC__byte j = 0; j < t.num_indices; ++j) {
                    CueIndexInfo idx;
                    idx.number = static_cast<int>(t.indices[j].number);
                    idx.offsetSamples = static_cast<int64_t>(t.indices[j].offset);
                    info.indices.push_back(idx);
                }
                res->cueTracks.push_back(std::move(info));
            }
            break;
        }
        case FLAC__METADATA_TYPE_PICTURE: {
            const auto& pic = metadata->data.picture;
            // Prefer Front Cover (type 3), otherwise keep the first picture found
            if (!res->picture.present || (pic.type == FLAC__STREAM_METADATA_PICTURE_TYPE_FRONT_COVER &&
                                          res->picture.pictureType != FLAC__STREAM_METADATA_PICTURE_TYPE_FRONT_COVER)) {
                res->picture.present = true;
                res->picture.pictureType = static_cast<int>(pic.type);
                res->picture.mimeType = pic.mime_type ? pic.mime_type : "";
                res->picture.description = pic.description ? reinterpret_cast<const char*>(pic.description) : "";
                res->picture.width = static_cast<int>(pic.width);
                res->picture.height = static_cast<int>(pic.height);
                res->picture.depth = static_cast<int>(pic.depth);
                res->picture.colors = static_cast<int>(pic.colors);
                if (pic.data && pic.data_length > 0) {
                    res->picture.data.assign(pic.data, pic.data + pic.data_length);
                } else {
                    res->picture.data.clear();
                }
            }
            break;
        }
        default:
            break;
    }
}

void inspectErrorCb(
    const FLAC__StreamDecoder*,
    FLAC__StreamDecoderErrorStatus status,
    void* clientData
) {
    auto* ctx = static_cast<InspectContext*>(clientData);
    ctx->sawError = true;
    if (ctx->errorMessage.empty()) {
        ctx->errorMessage = decoderErrorStatusToString(status);
    }
}

struct MetadataHolder {
    std::vector<FLAC__StreamMetadata*> blocks;

    ~MetadataHolder() {
        for (auto* b : blocks) {
            FLAC__metadata_object_delete(b);
        }
    }

    bool addVorbisComments(const std::vector<std::pair<std::string, std::string>>& comments) {
        if (comments.empty()) return true;
        FLAC__StreamMetadata* vc = FLAC__metadata_object_new(FLAC__METADATA_TYPE_VORBIS_COMMENT);
        if (!vc) return false;
        blocks.push_back(vc);

        for (const auto& kv : comments) {
            FLAC__StreamMetadata_VorbisComment_Entry entry;
            if (!FLAC__metadata_object_vorbiscomment_entry_from_name_value_pair(
                    &entry, kv.first.c_str(), kv.second.c_str())) {
                continue;
            }
            if (!FLAC__metadata_object_vorbiscomment_append_comment(vc, entry, /*copy=*/false)) {
                return false;
            }
        }
        return true;
    }

    bool addPicture(const PictureInfo& pic) {
        if (!pic.present || pic.data.empty()) return true;
        FLAC__StreamMetadata* p = FLAC__metadata_object_new(FLAC__METADATA_TYPE_PICTURE);
        if (!p) return false;
        blocks.push_back(p);

        p->data.picture.type = static_cast<FLAC__StreamMetadata_Picture_Type>(pic.pictureType);
        p->data.picture.width = static_cast<FLAC__uint32>(std::max(0, pic.width));
        p->data.picture.height = static_cast<FLAC__uint32>(std::max(0, pic.height));
        p->data.picture.depth = static_cast<FLAC__uint32>(std::max(0, pic.depth));
        p->data.picture.colors = static_cast<FLAC__uint32>(std::max(0, pic.colors));

        if (!pic.mimeType.empty()) {
            if (!FLAC__metadata_object_picture_set_mime_type(
                    p, const_cast<char*>(pic.mimeType.c_str()), /*copy=*/true)) {
                return false;
            }
        }
        if (!pic.description.empty()) {
            if (!FLAC__metadata_object_picture_set_description(
                    p,
                    reinterpret_cast<FLAC__byte*>(const_cast<char*>(pic.description.c_str())),
                    /*copy=*/true)) {
                return false;
            }
        }
        if (!FLAC__metadata_object_picture_set_data(
                p,
                const_cast<FLAC__byte*>(pic.data.data()),
                static_cast<FLAC__uint32>(pic.data.size()),
                /*copy=*/true)) {
            return false;
        }
        return true;
    }

    bool addCueSheet(const std::vector<CueTrackInfo>& cueTracks, int64_t totalSamples) {
        if (cueTracks.empty()) return true;
        FLAC__StreamMetadata* cs = FLAC__metadata_object_new(FLAC__METADATA_TYPE_CUESHEET);
        if (!cs) return false;
        blocks.push_back(cs);

        cs->data.cue_sheet.is_cd = true;
        cs->data.cue_sheet.lead_in = 88200; // standard 2s at 44.1kHz

        for (size_t i = 0; i < cueTracks.size(); ++i) {
            const auto& t = cueTracks[i];
            FLAC__StreamMetadata_CueSheet_Track* ct = FLAC__metadata_object_cuesheet_track_new();
            if (!ct) return false;
            ct->offset = static_cast<FLAC__uint64>(t.offsetSamples);
            ct->number = static_cast<FLAC__byte>(t.number);
            ct->type = t.isAudio ? 0 : 1;
            ct->pre_emphasis = t.preEmphasis ? 1 : 0;
            if (!t.isrc.empty()) {
                std::strncpy(ct->isrc, t.isrc.c_str(), sizeof(ct->isrc) - 1);
            }
            if (!FLAC__metadata_object_cuesheet_insert_track(
                    cs, static_cast<unsigned>(i), ct, /*copy=*/false)) {
                FLAC__metadata_object_cuesheet_track_delete(ct);
                return false;
            }
            for (size_t j = 0; j < t.indices.size(); ++j) {
                FLAC__StreamMetadata_CueSheet_Index idx;
                idx.offset = static_cast<FLAC__uint64>(t.indices[j].offsetSamples);
                idx.number = static_cast<FLAC__byte>(t.indices[j].number);
                if (!FLAC__metadata_object_cuesheet_track_insert_index(
                        cs, static_cast<unsigned>(i), static_cast<unsigned>(j), idx)) {
                    return false;
                }
            }
        }
        // Lead-out track 170
        FLAC__StreamMetadata_CueSheet_Track* leadOut = FLAC__metadata_object_cuesheet_track_new();
        if (leadOut) {
            leadOut->offset = static_cast<FLAC__uint64>(totalSamples);
            leadOut->number = 170;
            FLAC__metadata_object_cuesheet_insert_track(
                cs, static_cast<unsigned>(cueTracks.size()), leadOut, /*copy=*/false);
        }
        return true;
    }
};

struct FdWriteContext {
    int fd = -1;
    int64_t bytesWritten = 0;
    int64_t maxOffset = 0;
    bool writeFailed = false;
    bool diskFull = false;
    std::string errorMessage;
};

FLAC__StreamEncoderWriteStatus fdWriteCb(
    const FLAC__StreamEncoder*,
    const FLAC__byte buffer[],
    size_t bytes,
    unsigned /*samples*/,
    unsigned /*current_frame*/,
    void* clientData
) {
    auto* ctx = static_cast<FdWriteContext*>(clientData);
    if (ctx->fd < 0) return FLAC__STREAM_ENCODER_WRITE_STATUS_FATAL_ERROR;

    size_t total = 0;
    while (total < bytes) {
        ssize_t n = ::write(ctx->fd, buffer + total, bytes - total);
        if (n < 0) {
            if (errno == EINTR) continue;
            ctx->writeFailed = true;
            if (errno == ENOSPC) {
                ctx->diskFull = true;
                ctx->errorMessage = "Insufficient storage space (ENOSPC)";
            } else {
                ctx->errorMessage = std::string("Write error: ") + std::strerror(errno);
            }
            return FLAC__STREAM_ENCODER_WRITE_STATUS_FATAL_ERROR;
        }
        total += static_cast<size_t>(n);
    }

    off_t curPos = ::lseek(ctx->fd, 0, SEEK_CUR);
    if (curPos >= 0 && curPos > ctx->maxOffset) {
        ctx->maxOffset = static_cast<int64_t>(curPos);
        ctx->bytesWritten = ctx->maxOffset;
    } else if (curPos < 0) {
        ctx->bytesWritten += static_cast<int64_t>(bytes);
    }
    return FLAC__STREAM_ENCODER_WRITE_STATUS_OK;
}

FLAC__StreamEncoderSeekStatus fdSeekCb(
    const FLAC__StreamEncoder*,
    FLAC__uint64 absoluteByteOffset,
    void* clientData
) {
    auto* ctx = static_cast<FdWriteContext*>(clientData);
    if (ctx->fd < 0) return FLAC__STREAM_ENCODER_SEEK_STATUS_ERROR;
    off_t res = ::lseek(ctx->fd, static_cast<off_t>(absoluteByteOffset), SEEK_SET);
    if (res < 0) {
        if (errno == ESPIPE) return FLAC__STREAM_ENCODER_SEEK_STATUS_UNSUPPORTED;
        return FLAC__STREAM_ENCODER_SEEK_STATUS_ERROR;
    }
    return FLAC__STREAM_ENCODER_SEEK_STATUS_OK;
}

FLAC__StreamEncoderTellStatus fdTellCb(
    const FLAC__StreamEncoder*,
    FLAC__uint64* absoluteByteOffset,
    void* clientData
) {
    auto* ctx = static_cast<FdWriteContext*>(clientData);
    if (ctx->fd < 0) return FLAC__STREAM_ENCODER_TELL_STATUS_ERROR;
    off_t res = ::lseek(ctx->fd, 0, SEEK_CUR);
    if (res < 0) {
        if (errno == ESPIPE) return FLAC__STREAM_ENCODER_TELL_STATUS_UNSUPPORTED;
        return FLAC__STREAM_ENCODER_TELL_STATUS_ERROR;
    }
    *absoluteByteOffset = static_cast<FLAC__uint64>(res);
    return FLAC__STREAM_ENCODER_TELL_STATUS_OK;
}

struct ActiveTrackState {
    const TrackRequest* request = nullptr;
    TrackOutcome outcome;
    bool skippedOrFailed = false;
    bool started = false;
    bool finished = false;
    FLAC__StreamEncoder* encoder = nullptr;
    std::unique_ptr<MetadataHolder> metadata;
    FdWriteContext writeCtx;

    ~ActiveTrackState() {
        closeResources();
    }

    void closeResources() {
        if (encoder) {
            FLAC__stream_encoder_delete(encoder);
            encoder = nullptr;
        }
        if (writeCtx.fd >= 0) {
            ::close(writeCtx.fd);
            writeCtx.fd = -1;
        }
    }

    bool startEncoder(int sampleRate, int channels, int bitsPerSample) {
        started = true;
        ErrorCode openErr = ErrorCode::OK;
        std::string openMsg;
        int fd = openOutputFd(*request, openErr, openMsg);
        if (fd < 0) {
            outcome.ok = false;
            outcome.errorCode = openErr;
            outcome.errorMessage = openMsg;
            skippedOrFailed = true;
            return false;
        }
        writeCtx.fd = fd;

        encoder = FLAC__stream_encoder_new();
        if (!encoder) {
            outcome.ok = false;
            outcome.errorCode = ErrorCode::ENCODE_ERROR;
            outcome.errorMessage = "Failed to allocate FLAC encoder";
            skippedOrFailed = true;
            closeResources();
            return false;
        }

        const int level = std::clamp(request->compressionLevel, 0, 8);
        const int64_t expectedSamples = request->endSample - request->startSample;

        bool ok = true;
        ok = ok && FLAC__stream_encoder_set_channels(encoder, static_cast<unsigned>(channels));
        ok = ok && FLAC__stream_encoder_set_bits_per_sample(encoder, static_cast<unsigned>(bitsPerSample));
        ok = ok && FLAC__stream_encoder_set_sample_rate(encoder, static_cast<unsigned>(sampleRate));
        ok = ok && FLAC__stream_encoder_set_compression_level(encoder, static_cast<unsigned>(level));
        ok = ok && FLAC__stream_encoder_set_total_samples_estimate(encoder, static_cast<FLAC__uint64>(expectedSamples));

        metadata = std::make_unique<MetadataHolder>();
        if (ok) {
            ok = ok && metadata->addVorbisComments(request->vorbisComments);
            ok = ok && metadata->addPicture(request->picture);
            if (ok && !metadata->blocks.empty()) {
                ok = ok && FLAC__stream_encoder_set_metadata(
                    encoder,
                    metadata->blocks.data(),
                    static_cast<unsigned>(metadata->blocks.size()));
            }
        }

        if (!ok) {
            outcome.ok = false;
            outcome.errorCode = ErrorCode::ENCODE_ERROR;
            outcome.errorMessage = "Failed to configure FLAC encoder parameters";
            skippedOrFailed = true;
            closeResources();
            return false;
        }

        FLAC__StreamEncoderInitStatus initStatus = FLAC__stream_encoder_init_stream(
            encoder,
            fdWriteCb,
            fdSeekCb,
            fdTellCb,
            nullptr,
            &writeCtx
        );

        if (initStatus != FLAC__STREAM_ENCODER_INIT_STATUS_OK) {
            outcome.ok = false;
            outcome.errorCode = writeCtx.diskFull ? ErrorCode::DISK_FULL : ErrorCode::ENCODE_ERROR;
            outcome.errorMessage = writeCtx.errorMessage.empty()
                ? std::string("FLAC encoder init failed: ") + FLAC__StreamEncoderInitStatusString[initStatus]
                : writeCtx.errorMessage;
            skippedOrFailed = true;
            closeResources();
            return false;
        }

        return true;
    }

    void finalizeEncoder() {
        if (!started || finished || skippedOrFailed) return;
        finished = true;
        bool finishOk = true;
        if (encoder) {
            finishOk = FLAC__stream_encoder_finish(encoder) != 0;
        }
        int64_t bytesWritten = writeCtx.bytesWritten;
        bool writeFailed = writeCtx.writeFailed;
        bool diskFull = writeCtx.diskFull;
        std::string writeErr = writeCtx.errorMessage;
        closeResources();

        if (!finishOk || writeFailed) {
            outcome.ok = false;
            outcome.errorCode = diskFull ? ErrorCode::DISK_FULL : ErrorCode::ENCODE_ERROR;
            outcome.errorMessage = !writeErr.empty() ? writeErr : "Failed to finalize FLAC output";
        } else {
            outcome.ok = true;
            outcome.errorCode = ErrorCode::OK;
            outcome.bytesWritten = bytesWritten;
        }
    }

    void abortEncoder(ErrorCode code, const std::string& msg) {
        if (finished || skippedOrFailed) return;
        skippedOrFailed = true;
        outcome.ok = false;
        outcome.errorCode = code;
        outcome.errorMessage = msg;
        closeResources();
    }
};

struct SplitContext {
    int sampleRate = 0;
    int channels = 0;
    int bitsPerSample = 0;
    int64_t totalSamples = 0;
    bool sawStreamInfo = false;

    int64_t currentSample = 0;
    int64_t lastReportedSample = -1;
    int64_t maxNeededSample = 0;

    bool cancelled = false;
    bool decoderError = false;
    std::string decoderErrorMessage;
    bool earlyExit = false;

    std::vector<std::unique_ptr<ActiveTrackState>> tracks;
    std::vector<FLAC__int32> interleavedBuf;
    ProgressCallback progressCb;
};

void splitMetadataCb(
    const FLAC__StreamDecoder*,
    const FLAC__StreamMetadata* metadata,
    void* clientData
) {
    auto* ctx = static_cast<SplitContext*>(clientData);
    if (metadata->type == FLAC__METADATA_TYPE_STREAMINFO) {
        const auto& si = metadata->data.stream_info;
        ctx->sampleRate = static_cast<int>(si.sample_rate);
        ctx->channels = static_cast<int>(si.channels);
        ctx->bitsPerSample = static_cast<int>(si.bits_per_sample);
        ctx->totalSamples = static_cast<int64_t>(si.total_samples);
        ctx->sawStreamInfo = true;
    }
}

void splitErrorCb(
    const FLAC__StreamDecoder*,
    FLAC__StreamDecoderErrorStatus status,
    void* clientData
) {
    auto* ctx = static_cast<SplitContext*>(clientData);
    ctx->decoderError = true;
    if (ctx->decoderErrorMessage.empty()) {
        ctx->decoderErrorMessage = decoderErrorStatusToString(status);
    }
}

FLAC__StreamDecoderWriteStatus splitWriteCb(
    const FLAC__StreamDecoder*,
    const FLAC__Frame* frame,
    const FLAC__int32* const buffer[],
    void* clientData
) {
    auto* ctx = static_cast<SplitContext*>(clientData);
    const int64_t blockSize = static_cast<int64_t>(frame->header.blocksize);
    const int channels = static_cast<int>(frame->header.channels);
    if (channels != ctx->channels || ctx->channels <= 0) {
        ctx->decoderError = true;
        ctx->decoderErrorMessage = "Unexpected channel count change mid-stream";
        return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT;
    }

    const int64_t frameStart = ctx->currentSample;
    const int64_t frameEnd = frameStart + blockSize;
    int activeTrackIndex = -1;
    int remaining = 0;

    for (auto& statePtr : ctx->tracks) {
        auto& st = *statePtr;
        if (st.finished || st.skippedOrFailed) continue;
        remaining++;

        const int64_t tStart = st.request->startSample;
        const int64_t tEnd = st.request->endSample;

        if (frameEnd <= tStart) continue;
        if (frameStart >= tEnd) {
            st.finalizeEncoder();
            remaining--;
            continue;
        }

        if (!st.started) {
            if (!st.startEncoder(ctx->sampleRate, ctx->channels, ctx->bitsPerSample)) {
                remaining--;
                continue;
            }
        }

        activeTrackIndex = st.request->trackIndex;
        const int64_t overlapStart = std::max(frameStart, tStart);
        const int64_t overlapEnd = std::min(frameEnd, tEnd);
        const int64_t offsetInFrame = overlapStart - frameStart;
        const int64_t count = overlapEnd - overlapStart;

        if (count > 0) {
            const size_t needed = static_cast<size_t>(count) * static_cast<size_t>(channels);
            if (ctx->interleavedBuf.size() < needed) {
                ctx->interleavedBuf.resize(needed);
            }
            for (int64_t s = 0; s < count; ++s) {
                const int64_t srcIdx = offsetInFrame + s;
                const size_t dstBase = static_cast<size_t>(s) * static_cast<size_t>(channels);
                for (int ch = 0; ch < channels; ++ch) {
                    ctx->interleavedBuf[dstBase + static_cast<size_t>(ch)] = buffer[ch][srcIdx];
                }
            }

            FLAC__bool encOk = FLAC__stream_encoder_process_interleaved(
                st.encoder,
                ctx->interleavedBuf.data(),
                static_cast<unsigned>(count)
            );
            if (!encOk) {
                ErrorCode code = st.writeCtx.diskFull ? ErrorCode::DISK_FULL : ErrorCode::ENCODE_ERROR;
                std::string msg = !st.writeCtx.errorMessage.empty()
                    ? st.writeCtx.errorMessage
                    : "FLAC encoding failed during processing";
                st.abortEncoder(code, msg);
                remaining--;
                continue;
            }
            st.outcome.samplesWritten += count;
        }

        if (overlapEnd >= tEnd) {
            st.finalizeEncoder();
            remaining--;
        }
    }

    ctx->currentSample = frameEnd;

    if (ctx->progressCb) {
        const int64_t reportStep = std::max<int64_t>(ctx->sampleRate / 2, 16384);
        if (ctx->lastReportedSample < 0 ||
            (ctx->currentSample - ctx->lastReportedSample) >= reportStep ||
            ctx->currentSample >= ctx->maxNeededSample ||
            remaining == 0) {
            ctx->lastReportedSample = ctx->currentSample;
            const int64_t progressTotal = std::max<int64_t>(ctx->maxNeededSample, 1);
            const int64_t clampedCurrent = std::min(ctx->currentSample, progressTotal);
            if (!ctx->progressCb(clampedCurrent, progressTotal, activeTrackIndex)) {
                ctx->cancelled = true;
                return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT;
            }
        }
    }

    if (remaining == 0) {
        ctx->earlyExit = true;
        return FLAC__STREAM_DECODER_WRITE_STATUS_ABORT;
    }

    return FLAC__STREAM_DECODER_WRITE_STATUS_CONTINUE;
}

} // namespace

InspectResult inspectFlac(int inputFd, const std::string& inputPath) {
    InspectResult result;
    std::string openErr;
    FILE* file = openInputFile(inputFd, inputPath, openErr);
    if (!file) {
        result.errorCode = ErrorCode::IO_ERROR;
        result.errorMessage = openErr;
        return result;
    }

    FLAC__StreamDecoder* decoder = FLAC__stream_decoder_new();
    if (!decoder) {
        std::fclose(file);
        result.errorCode = ErrorCode::CORRUPT_FLAC;
        result.errorMessage = "Failed to allocate FLAC decoder";
        return result;
    }

    FLAC__stream_decoder_set_metadata_respond_all(decoder);

    InspectContext ctx;
    ctx.result = &result;

    FLAC__StreamDecoderInitStatus initStatus = FLAC__stream_decoder_init_FILE(
        decoder,
        file,
        inspectWriteCb,
        inspectMetadataCb,
        inspectErrorCb,
        &ctx
    );

    if (initStatus != FLAC__STREAM_DECODER_INIT_STATUS_OK) {
        FLAC__stream_decoder_delete(decoder);
        result.errorCode = ErrorCode::CORRUPT_FLAC;
        result.errorMessage = std::string("FLAC decoder init failed: ") +
            FLAC__StreamDecoderInitStatusString[initStatus];
        return result;
    }

    FLAC__bool metaOk = FLAC__stream_decoder_process_until_end_of_metadata(decoder);
    FLAC__stream_decoder_finish(decoder);
    FLAC__stream_decoder_delete(decoder);

    if (!metaOk || !ctx.sawStreamInfo || ctx.sawError ||
        result.sampleRate <= 0 || result.channels <= 0 || result.bitsPerSample <= 0) {
        result.ok = false;
        result.errorCode = ErrorCode::CORRUPT_FLAC;
        result.errorMessage = !ctx.errorMessage.empty()
            ? ctx.errorMessage
            : "Invalid or corrupted FLAC header metadata";
        return result;
    }

    result.ok = true;
    result.errorCode = ErrorCode::OK;
    return result;
}

std::vector<TrackOutcome> splitFlacTracks(
    int inputFd,
    const std::string& inputPath,
    const std::vector<TrackRequest>& requests,
    const ProgressCallback& progressCb
) {
    std::vector<TrackOutcome> outcomes(requests.size());
    for (size_t i = 0; i < requests.size(); ++i) {
        outcomes[i].trackIndex = requests[i].trackIndex;
    }
    if (requests.empty()) return outcomes;

    std::string openErr;
    FILE* file = openInputFile(inputFd, inputPath, openErr);
    if (!file) {
        for (auto& o : outcomes) {
            o.ok = false;
            o.errorCode = ErrorCode::IO_ERROR;
            o.errorMessage = openErr;
        }
        return outcomes;
    }

    FLAC__StreamDecoder* decoder = FLAC__stream_decoder_new();
    if (!decoder) {
        std::fclose(file);
        for (auto& o : outcomes) {
            o.ok = false;
            o.errorCode = ErrorCode::CORRUPT_FLAC;
            o.errorMessage = "Failed to allocate FLAC decoder";
        }
        return outcomes;
    }

    FLAC__stream_decoder_set_md5_checking(decoder, true);

    SplitContext ctx;
    ctx.progressCb = progressCb;

    FLAC__StreamDecoderInitStatus initStatus = FLAC__stream_decoder_init_FILE(
        decoder,
        file,
        splitWriteCb,
        splitMetadataCb,
        splitErrorCb,
        &ctx
    );

    if (initStatus != FLAC__STREAM_DECODER_INIT_STATUS_OK) {
        FLAC__stream_decoder_delete(decoder);
        std::string msg = std::string("FLAC decoder init failed: ") +
            FLAC__StreamDecoderInitStatusString[initStatus];
        for (auto& o : outcomes) {
            o.ok = false;
            o.errorCode = ErrorCode::CORRUPT_FLAC;
            o.errorMessage = msg;
        }
        return outcomes;
    }

    if (!FLAC__stream_decoder_process_until_end_of_metadata(decoder) ||
        !ctx.sawStreamInfo || ctx.decoderError ||
        ctx.sampleRate <= 0 || ctx.channels <= 0 || ctx.bitsPerSample <= 0) {
        std::string msg = !ctx.decoderErrorMessage.empty()
            ? ctx.decoderErrorMessage
            : "Corrupted or invalid FLAC metadata";
        FLAC__stream_decoder_finish(decoder);
        FLAC__stream_decoder_delete(decoder);
        for (auto& o : outcomes) {
            o.ok = false;
            o.errorCode = ErrorCode::CORRUPT_FLAC;
            o.errorMessage = msg;
        }
        return outcomes;
    }

    // Prepare per-track states and validate bounds against STREAMINFO
    ctx.tracks.reserve(requests.size());
    int validCount = 0;
    for (size_t i = 0; i < requests.size(); ++i) {
        auto st = std::make_unique<ActiveTrackState>();
        st->request = &requests[i];
        st->outcome.trackIndex = requests[i].trackIndex;

        const bool hasTotal = ctx.totalSamples > 0;
        if (requests[i].startSample < 0 || requests[i].endSample <= requests[i].startSample ||
            (hasTotal && requests[i].endSample > ctx.totalSamples)) {
            st->abortEncoder(ErrorCode::INVALID_ARGS, "Invalid track sample range");
        } else {
            ctx.maxNeededSample = std::max(ctx.maxNeededSample, requests[i].endSample);
            validCount++;
        }
        ctx.tracks.push_back(std::move(st));
    }

    if (validCount > 0) {
        FLAC__stream_decoder_process_until_end_of_stream(decoder);
    }

    bool reachedEof = !ctx.earlyExit && !ctx.cancelled && !ctx.decoderError;
    FLAC__bool md5Ok = FLAC__stream_decoder_finish(decoder);
    FLAC__stream_decoder_delete(decoder);

    // Finalize or fail any remaining tracks
    for (auto& statePtr : ctx.tracks) {
        auto& st = *statePtr;
        if (st.finished || st.skippedOrFailed) continue;
        if (ctx.cancelled) {
            st.abortEncoder(ErrorCode::CANCELLED, "Operation cancelled");
        } else if (ctx.decoderError) {
            st.abortEncoder(ErrorCode::CORRUPT_FLAC,
                            ctx.decoderErrorMessage.empty() ? "Corrupted FLAC stream" : ctx.decoderErrorMessage);
        } else if (st.started && st.outcome.samplesWritten == (st.request->endSample - st.request->startSample)) {
            st.finalizeEncoder();
        } else if (!st.started && ctx.totalSamples == 0) {
            st.abortEncoder(ErrorCode::CORRUPT_FLAC, "Stream ended before track start");
        } else {
            st.abortEncoder(ErrorCode::CORRUPT_FLAC, "Unexpected end of FLAC stream (truncated file)");
        }
    }

    // If we decoded cleanly all the way to EOF and libFLAC detected an MD5 mismatch, report corruption
    if (reachedEof && !md5Ok) {
        for (auto& statePtr : ctx.tracks) {
            auto& st = *statePtr;
            if (st.outcome.ok) {
                st.outcome.ok = false;
                st.outcome.errorCode = ErrorCode::CORRUPT_FLAC;
                st.outcome.errorMessage = "Source FLAC MD5 checksum mismatch";
            }
        }
    }

    for (size_t i = 0; i < ctx.tracks.size(); ++i) {
        outcomes[i] = ctx.tracks[i]->outcome;
    }

    return outcomes;
}

bool generateTestFlac(
    const std::string& outputPath,
    int sampleRate,
    int channels,
    int bitsPerSample,
    int64_t totalSamples,
    int compressionLevel,
    const std::vector<std::pair<std::string, std::string>>& vorbisComments,
    const PictureInfo& picture,
    const std::vector<CueTrackInfo>& cueTracks,
    std::string& errorOut
) {
    if (sampleRate <= 0 || channels <= 0 || bitsPerSample <= 0 || totalSamples <= 0) {
        errorOut = "Invalid test FLAC parameters";
        return false;
    }

    FLAC__StreamEncoder* encoder = FLAC__stream_encoder_new();
    if (!encoder) {
        errorOut = "Failed to allocate FLAC encoder";
        return false;
    }

    bool ok = true;
    ok = ok && FLAC__stream_encoder_set_channels(encoder, static_cast<unsigned>(channels));
    ok = ok && FLAC__stream_encoder_set_bits_per_sample(encoder, static_cast<unsigned>(bitsPerSample));
    ok = ok && FLAC__stream_encoder_set_sample_rate(encoder, static_cast<unsigned>(sampleRate));
    ok = ok && FLAC__stream_encoder_set_compression_level(encoder, static_cast<unsigned>(std::clamp(compressionLevel, 0, 8)));
    ok = ok && FLAC__stream_encoder_set_total_samples_estimate(encoder, static_cast<FLAC__uint64>(totalSamples));

    MetadataHolder meta;
    ok = ok && meta.addVorbisComments(vorbisComments);
    ok = ok && meta.addPicture(picture);
    ok = ok && meta.addCueSheet(cueTracks, totalSamples);
    if (ok && !meta.blocks.empty()) {
        ok = ok && FLAC__stream_encoder_set_metadata(
            encoder, meta.blocks.data(), static_cast<unsigned>(meta.blocks.size()));
    }

    if (!ok) {
        FLAC__stream_encoder_delete(encoder);
        errorOut = "Failed to configure test FLAC encoder";
        return false;
    }

    FLAC__StreamEncoderInitStatus status = FLAC__stream_encoder_init_file(
        encoder, outputPath.c_str(), nullptr, nullptr);
    if (status != FLAC__STREAM_ENCODER_INIT_STATUS_OK) {
        errorOut = std::string("init_file failed: ") + FLAC__StreamEncoderInitStatusString[status];
        FLAC__stream_encoder_delete(encoder);
        return false;
    }

    const int64_t maxAmp = (1LL << (bitsPerSample - 1)) - 1;
    const int64_t minAmp = -(1LL << (bitsPerSample - 1));
    const size_t chunkFrames = 4096;
    std::vector<FLAC__int32> buf(chunkFrames * static_cast<size_t>(channels));

    // Deterministic non-trivial signal exercising full bit depth (16-bit & 24-bit)
    uint32_t lfsr = 0xACE1u;
    int64_t written = 0;
    while (written < totalSamples) {
        size_t n = static_cast<size_t>(std::min<int64_t>(chunkFrames, totalSamples - written));
        for (size_t i = 0; i < n; ++i) {
            int64_t idx = written + static_cast<int64_t>(i);
            double t = static_cast<double>(idx) / static_cast<double>(sampleRate);
            for (int ch = 0; ch < channels; ++ch) {
                lfsr = lfsr * 1664525u + 1013904223u;
                double freq = 220.0 + ch * 110.0 + 40.0 * std::sin(t * 2.0);
                double wave = 0.7 * std::sin(2.0 * 3.14159265358979323846 * freq * t);
                double noise = (static_cast<double>(lfsr) / 4294967296.0 - 0.5) * 0.15;
                int64_t sample = static_cast<int64_t>(std::llround((wave + noise) * static_cast<double>(maxAmp)));
                sample = std::clamp(sample, minAmp, maxAmp);
                buf[i * static_cast<size_t>(channels) + static_cast<size_t>(ch)] = static_cast<FLAC__int32>(sample);
            }
        }
        if (!FLAC__stream_encoder_process_interleaved(encoder, buf.data(), static_cast<unsigned>(n))) {
            errorOut = "process_interleaved failed during test FLAC generation";
            FLAC__stream_encoder_delete(encoder);
            return false;
        }
        written += static_cast<int64_t>(n);
    }

    bool finished = FLAC__stream_encoder_finish(encoder) != 0;
    FLAC__stream_encoder_delete(encoder);
    if (!finished) {
        errorOut = "finish failed during test FLAC generation";
        return false;
    }
    return true;
}

namespace {

struct PcmCollector {
    int sampleRate = 0;
    int channels = 0;
    int bitsPerSample = 0;
    bool error = false;
    std::string errorMsg;
    std::vector<FLAC__int32> samples;
};

void collectMetaCb(const FLAC__StreamDecoder*, const FLAC__StreamMetadata* m, void* cd) {
    auto* c = static_cast<PcmCollector*>(cd);
    if (m->type == FLAC__METADATA_TYPE_STREAMINFO) {
        c->sampleRate = static_cast<int>(m->data.stream_info.sample_rate);
        c->channels = static_cast<int>(m->data.stream_info.channels);
        c->bitsPerSample = static_cast<int>(m->data.stream_info.bits_per_sample);
    }
}

void collectErrCb(const FLAC__StreamDecoder*, FLAC__StreamDecoderErrorStatus s, void* cd) {
    auto* c = static_cast<PcmCollector*>(cd);
    c->error = true;
    c->errorMsg = decoderErrorStatusToString(s);
}

FLAC__StreamDecoderWriteStatus collectWriteCb(
    const FLAC__StreamDecoder*,
    const FLAC__Frame* frame,
    const FLAC__int32* const buffer[],
    void* cd
) {
    auto* c = static_cast<PcmCollector*>(cd);
    const unsigned bs = frame->header.blocksize;
    const unsigned chs = frame->header.channels;
    for (unsigned s = 0; s < bs; ++s) {
        for (unsigned ch = 0; ch < chs; ++ch) {
            c->samples.push_back(buffer[ch][s]);
        }
    }
    return FLAC__STREAM_DECODER_WRITE_STATUS_CONTINUE;
}

bool decodeAllPcm(const std::string& path, PcmCollector& out) {
    FLAC__StreamDecoder* dec = FLAC__stream_decoder_new();
    if (!dec) {
        out.errorMsg = "Failed to allocate decoder";
        return false;
    }
    FLAC__stream_decoder_set_md5_checking(dec, true);
    if (FLAC__stream_decoder_init_file(dec, path.c_str(), collectWriteCb, collectMetaCb, collectErrCb, &out)
        != FLAC__STREAM_DECODER_INIT_STATUS_OK) {
        out.errorMsg = "Failed to open " + path;
        FLAC__stream_decoder_delete(dec);
        return false;
    }
    FLAC__bool proc = FLAC__stream_decoder_process_until_end_of_stream(dec);
    FLAC__bool fin = FLAC__stream_decoder_finish(dec);
    FLAC__stream_decoder_delete(dec);
    if (!proc || !fin || out.error) {
        if (out.errorMsg.empty()) out.errorMsg = "Decode or MD5 verification failed for " + path;
        return false;
    }
    return true;
}

} // namespace

std::string verifyConcatenatedPcmEqual(
    const std::string& originalPath,
    const std::vector<std::string>& trackPaths
) {
    PcmCollector orig;
    if (!decodeAllPcm(originalPath, orig)) {
        return "Failed to decode original: " + orig.errorMsg;
    }

    size_t cursor = 0;
    for (size_t i = 0; i < trackPaths.size(); ++i) {
        PcmCollector trk;
        if (!decodeAllPcm(trackPaths[i], trk)) {
            return "Failed to decode track " + std::to_string(i) + ": " + trk.errorMsg;
        }
        if (trk.sampleRate != orig.sampleRate ||
            trk.channels != orig.channels ||
            trk.bitsPerSample != orig.bitsPerSample) {
            return "Format mismatch on track " + std::to_string(i);
        }
        if (cursor + trk.samples.size() > orig.samples.size()) {
            return "Concatenated tracks exceed original sample count at track " + std::to_string(i);
        }
        for (size_t k = 0; k < trk.samples.size(); ++k) {
            if (trk.samples[k] != orig.samples[cursor + k]) {
                return "PCM mismatch at track " + std::to_string(i) +
                    " interleaved index " + std::to_string(k) +
                    " (global " + std::to_string(cursor + k) +
                    "): expected " + std::to_string(orig.samples[cursor + k]) +
                    ", got " + std::to_string(trk.samples[k]);
            }
        }
        cursor += trk.samples.size();
    }

    if (cursor != orig.samples.size()) {
        return "Concatenated sample count mismatch: expected " + std::to_string(orig.samples.size()) +
            ", got " + std::to_string(cursor);
    }

    return "";
}

} // namespace flaccue
