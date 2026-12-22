#pragma once

#include <cstdint>
#include <functional>
#include <string>
#include <utility>
#include <vector>

namespace flaccue {

enum class ErrorCode : int {
    OK = 0,
    IO_ERROR = 1,
    CORRUPT_FLAC = 2,
    INVALID_ARGS = 3,
    CANCELLED = 4,
    DISK_FULL = 5,
    ENCODE_ERROR = 6,
};

struct CueIndexInfo {
    int number = 0;
    int64_t offsetSamples = 0;
};

struct CueTrackInfo {
    int number = 0;
    int64_t offsetSamples = 0;
    std::string isrc;
    bool isAudio = true;
    bool preEmphasis = false;
    std::vector<CueIndexInfo> indices;
};

struct PictureInfo {
    bool present = false;
    int pictureType = 3;
    std::string mimeType;
    std::string description;
    int width = 0;
    int height = 0;
    int depth = 0;
    int colors = 0;
    std::vector<uint8_t> data;
};

struct InspectResult {
    bool ok = false;
    ErrorCode errorCode = ErrorCode::OK;
    std::string errorMessage;

    int sampleRate = 0;
    int channels = 0;
    int bitsPerSample = 0;
    int64_t totalSamples = 0;
    std::string md5Hex;

    std::vector<std::pair<std::string, std::string>> vorbisComments;

    bool hasEmbeddedCueSheet = false;
    std::string cueMediaCatalogNumber;
    int64_t cueLeadInSamples = 0;
    bool cueIsCompactDisc = true;
    std::vector<CueTrackInfo> cueTracks;

    PictureInfo picture;
};

struct TrackRequest {
    int trackIndex = 0;
    int64_t startSample = 0;
    int64_t endSample = 0;
    int outputFd = -1;
    std::string outputPath;
    int compressionLevel = 5;
    std::vector<std::pair<std::string, std::string>> vorbisComments;
    PictureInfo picture;
};

struct TrackOutcome {
    int trackIndex = 0;
    bool ok = false;
    ErrorCode errorCode = ErrorCode::OK;
    std::string errorMessage;
    int64_t samplesWritten = 0;
    int64_t bytesWritten = 0;
};

// Return false to cancel splitting immediately.
using ProgressCallback = std::function<bool(int64_t currentSample, int64_t totalSamples, int currentTrackIndex)>;

InspectResult inspectFlac(int inputFd, const std::string& inputPath);

std::vector<TrackOutcome> splitFlacTracks(
    int inputFd,
    const std::string& inputPath,
    const std::vector<TrackRequest>& requests,
    const ProgressCallback& progressCb
);

// Helper used by unit tests to generate deterministic FLAC fixtures with arbitrary bit depth/sample rate.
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
);

// Helper used by unit tests to verify concatenated decoded PCM of split tracks matches original bit-for-bit.
// Returns empty string on exact match, or human-readable mismatch description.
std::string verifyConcatenatedPcmEqual(
    const std::string& originalPath,
    const std::vector<std::string>& trackPaths
);

} // namespace flaccue
