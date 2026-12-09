#include <algorithm>
#include <array>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <exception>
#include <memory>
#include <mutex>
#include <string>
#include <utility>
#include <vector>

#include <android/log.h>
#include <jni.h>
#include <oboe/Oboe.h>

#include "swing_renderer.h"
#include "wub_renderer.h"

namespace {

constexpr const char* kLogTag = "FJOboe";
constexpr const char* kPackageName = "com.foreverjukebox.app";
constexpr const char* kPlaybackAttributionTag = "audio_playback";
constexpr double kPi = 3.14159265358979323846;
// Butterworth: a flat passband with no resonant bump, so a hot master cannot be
// pushed past full scale by the high/low pass mode filters themselves.
constexpr float kBiquadQ = 0.70710678f;
// A bandpass peaks at 0 dB regardless of Q, so Q only sets bandwidth here. This
// matches the web player's lofi bandpass so the two platforms share a tone.
constexpr float kBandPassQ = 1.0f;
constexpr double kPanRadiansPerSecond = 0.42;
constexpr double kJumpFrameEpsilon = 2.0;
constexpr double kMaxLateJumpFrames = 8.0;
constexpr double kMinJumpScheduleLeadFrames = kMaxLateJumpFrames;
constexpr float kNormalDuckingVolume = 1.0f;
constexpr float kDuckedVolume = 0.2f;
constexpr float kDuckingRampSpeed = 0.0002f;
constexpr int32_t kMaxAudioModeCode = 10;
constexpr int32_t kMinIntensity = 50;
constexpr int32_t kMaxIntensity = 150;
constexpr int32_t kDefaultIntensity = 100;
constexpr int32_t kEightBitDepth = 8;
constexpr int32_t kEightBitCrushSampleRate = 8000;
constexpr int32_t kBitcrusherLevels = 1 << kEightBitDepth;
constexpr float kCathedralReverbSeconds = 4.75f;
constexpr float kCathedralReverbDecay = 2.5f;
constexpr int32_t kCathedralTapCount = 64;
constexpr int32_t kCowbellSampleCount = 19;
constexpr float kLimiterAttackSeconds = 0.001f;
constexpr float kLimiterReleaseSeconds = 0.250f;
// Mono ring of rendered output for the spectrum tap; a read takes at most half of it.
constexpr int64_t kSpectrumTapFrames = 4096;
constexpr int64_t kSpectrumTapMask = kSpectrumTapFrames - 1;
constexpr int32_t kSpectrumTapMaxRead = static_cast<int32_t>(kSpectrumTapFrames / 2);

enum class AudioMode {
    Off = 0,
    Nightcore = 1,
    Daycore = 2,
    Vaporwave = 3,
    EightD = 4,
    Lofi = 5,
    EightBit = 6,
    Underwater = 7,
    Cathedral = 8,
    Cowbell = 9,
    Swing = 10
};

struct AudioModeSettings {
    double rate = 1.0;
    float highPassFrequency = 0.0f;
    float lowPassFrequency = 0.0f;
    bool useBandPass = false;
    bool useEightBitBuffer = false;
    bool bitCrush = false;
    float dryMix = 1.0f;
    float reverbMix = 0.0f;
    bool cathedralReverb = false;
    bool pan = false;
    bool useSwingBuffer = false;
};

struct CowbellSample {
    std::vector<int16_t> data;
    int32_t sampleRate = 44100;
    int32_t channelCount = 2;

    int64_t frameCount() const {
        if (channelCount <= 0) return 0;
        return static_cast<int64_t>(data.size() / static_cast<size_t>(channelCount));
    }
};

struct CowbellHit {
    int32_t sampleIndex = -1;
    double targetSourceFrame = 0.0;
    double sampleFrame = 0.0;
    float leftVolume = 0.0f;
    float rightVolume = 0.0f;
    bool active = false;
};

AudioModeSettings settingsForMode(int32_t mode) {
    switch (static_cast<AudioMode>(mode)) {
        case AudioMode::Nightcore:
            return {1.2, 150.0f, 0.0f, false, false, false, 1.0f, 0.0f, false, false};
        case AudioMode::Daycore:
            return {0.8, 0.0f, 0.0f, false, false, false, 1.0f, 0.4f, false, false};
        case AudioMode::Vaporwave:
            return {0.65, 0.0f, 1000.0f, false, false, false, 1.0f, 0.6f, false, false};
        case AudioMode::EightD:
            return {1.0, 0.0f, 0.0f, false, false, false, 1.0f, 0.5f, false, true};
        case AudioMode::Lofi:
            return {1.0, 0.0f, 2000.0f, true, false, false, 1.0f, 0.1f, false, false};
        case AudioMode::EightBit:
            return {1.0, 0.0f, 0.0f, false, true, true, 1.0f, 0.0f, false, false};
        case AudioMode::Underwater:
            return {1.0, 0.0f, 400.0f, false, false, false, 1.0f, 0.0f, false, false};
        case AudioMode::Cathedral:
            return {1.0, 150.0f, 5500.0f, false, false, false, 0.70f, 0.90f, true, false};
        case AudioMode::Swing:
            return {1.0, 0.0f, 0.0f, false, false, false, 1.0f, 0.0f, false, false, true};
        case AudioMode::Cowbell:
        case AudioMode::Off:
        default:
            return {};
    }
}

// Only reverb modes can sum past full scale (dry <= 1.0 plus a wet tail), so
// only they route through the limiter. Everything else reaches the output
// untouched, exactly as the web player wires it.
bool audioModeNeedsLimiter(const AudioModeSettings& settings) {
    return settings.reverbMix > 0.0f;
}

int32_t sanitizeAudioModeCode(int32_t mode) {
    if (mode < 0 || mode > kMaxAudioModeCode) {
        return static_cast<int32_t>(AudioMode::Off);
    }
    return mode;
}

bool modeSupportsIntensity(int32_t mode) {
    switch (static_cast<AudioMode>(mode)) {
        case AudioMode::Nightcore:
        case AudioMode::Daycore:
        case AudioMode::Vaporwave:
            return true;
        default:
            return false;
    }
}

int32_t sanitizeIntensity(int32_t mode, int32_t intensity) {
    if (!modeSupportsIntensity(mode)) {
        return kDefaultIntensity;
    }
    return std::clamp(intensity, kMinIntensity, kMaxIntensity);
}

// Mode and intensity are packed into one atomic so the render thread can
// never observe a new mode paired with a stale intensity (or vice versa).
int32_t packModeAndIntensity(int32_t mode, int32_t intensity) {
    return (mode << 16) | (intensity & 0xFFFF);
}

int32_t modeOfPacked(int32_t packed) {
    return packed >> 16;
}

int32_t intensityOfPacked(int32_t packed) {
    return packed & 0xFFFF;
}

AudioModeSettings settingsForMode(int32_t mode, int32_t intensity) {
    AudioModeSettings settings = settingsForMode(mode);
    // At the default intensity the preset must pass through untouched so
    // pre-intensity favorites and shares sound bit-identical.
    if (intensity == kDefaultIntensity || !modeSupportsIntensity(mode)) {
        return settings;
    }
    const double i = intensity / 100.0;
    settings.rate = 1.0 + (settings.rate - 1.0) * i;
    if (settings.reverbMix > 0.0f) {
        settings.reverbMix =
            std::min(1.0f, settings.reverbMix * static_cast<float>(i));
    }
    // Filter cutoffs scale in octaves: pitch perception is logarithmic, so the
    // high-pass opens upward and the low-pass closes downward with intensity.
    if (settings.highPassFrequency > 0.0f) {
        settings.highPassFrequency *= std::exp2(static_cast<float>(i - 1.0));
    }
    if (settings.lowPassFrequency > 0.0f) {
        settings.lowPassFrequency *= std::exp2(static_cast<float>(1.0 - i));
    }
    return settings;
}

int16_t floatToInt16Sample(float sample) {
    const float clamped = std::clamp(sample, -1.0f, 0.9999695f);
    return static_cast<int16_t>(std::lrint(clamped * 32768.0f));
}

float quantizeEightBitSample(float sample) {
    const float clamped = std::clamp(sample, -1.0f, 1.0f);
    const float normalized = (clamped + 1.0f) * 0.5f;
    const float quantized = std::round(normalized * (kBitcrusherLevels - 1)) /
                            static_cast<float>(kBitcrusherLevels - 1);
    return quantized * 2.0f - 1.0f;
}

std::vector<int16_t> renderEightBitPcm(
    const std::vector<int16_t>& source,
    int32_t sampleRate,
    int32_t channelCount) {
    if (source.empty() || sampleRate <= 0 || channelCount <= 0) {
        return {};
    }
    std::vector<int16_t> output(source.size(), 0);
    const int64_t totalFrames =
        static_cast<int64_t>(source.size() / static_cast<size_t>(channelCount));
    const int32_t holdFrames = std::max(
        1,
        static_cast<int32_t>(std::lround(
            static_cast<double>(sampleRate) / static_cast<double>(kEightBitCrushSampleRate))));
    for (int32_t channel = 0; channel < channelCount; channel += 1) {
        for (int64_t frame = 0; frame < totalFrames; frame += holdFrames) {
            const size_t sourceOffset = static_cast<size_t>(frame * channelCount + channel);
            const float sample = static_cast<float>(source[sourceOffset]) / 32768.0f;
            const int16_t quantized = floatToInt16Sample(quantizeEightBitSample(sample));
            const int64_t endFrame = std::min<int64_t>(totalFrames, frame + holdFrames);
            for (int64_t heldFrame = frame; heldFrame < endFrame; heldFrame += 1) {
                const size_t targetOffset =
                    static_cast<size_t>(heldFrame * channelCount + channel);
                output[targetOffset] = quantized;
            }
        }
    }
    return output;
}

class BiquadFilter {
public:
    enum class Type {
        LowPass,
        HighPass,
        BandPass
    };

    explicit BiquadFilter(int32_t channelCount) {
        resize(channelCount);
    }

    void resize(int32_t channelCount) {
        mZ1.assign(static_cast<size_t>(channelCount), 0.0f);
        mZ2.assign(static_cast<size_t>(channelCount), 0.0f);
    }

    void reset() {
        std::fill(mZ1.begin(), mZ1.end(), 0.0f);
        std::fill(mZ2.begin(), mZ2.end(), 0.0f);
    }

    void configure(Type type, float frequency, int32_t sampleRate) {
        reset();
        if (frequency <= 0.0f || sampleRate <= 0) {
            mEnabled = false;
            return;
        }
        const float nyquist = static_cast<float>(sampleRate) * 0.5f;
        const float safeFrequency = std::clamp(frequency, 10.0f, nyquist - 10.0f);
        const float omega = static_cast<float>(2.0 * kPi) * safeFrequency /
                            static_cast<float>(sampleRate);
        const float sinOmega = std::sin(omega);
        const float cosOmega = std::cos(omega);
        const float q = type == Type::BandPass ? kBandPassQ : kBiquadQ;
        const float alpha = sinOmega / (2.0f * q);

        float b0 = 0.0f;
        float b1 = 0.0f;
        float b2 = 0.0f;
        const float a0 = 1.0f + alpha;
        float a1 = -2.0f * cosOmega;
        float a2 = 1.0f - alpha;

        switch (type) {
            case Type::LowPass:
                b0 = (1.0f - cosOmega) * 0.5f;
                b1 = 1.0f - cosOmega;
                b2 = (1.0f - cosOmega) * 0.5f;
                break;
            case Type::HighPass:
                b0 = (1.0f + cosOmega) * 0.5f;
                b1 = -(1.0f + cosOmega);
                b2 = (1.0f + cosOmega) * 0.5f;
                break;
            case Type::BandPass:
                b0 = alpha;
                b1 = 0.0f;
                b2 = -alpha;
                break;
        }

        mB0 = b0 / a0;
        mB1 = b1 / a0;
        mB2 = b2 / a0;
        mA1 = a1 / a0;
        mA2 = a2 / a0;
        mEnabled = true;
    }

    float process(float input, int32_t channel) {
        if (!mEnabled) {
            return input;
        }
        const size_t index = static_cast<size_t>(channel);
        const float output = mB0 * input + mZ1[index];
        mZ1[index] = mB1 * input - mA1 * output + mZ2[index];
        mZ2[index] = mB2 * input - mA2 * output;
        return output;
    }

private:
    bool mEnabled = false;
    float mB0 = 1.0f;
    float mB1 = 0.0f;
    float mB2 = 0.0f;
    float mA1 = 0.0f;
    float mA2 = 0.0f;
    std::vector<float> mZ1;
    std::vector<float> mZ2;
};

class SimpleReverb {
public:
    SimpleReverb(int32_t sampleRate, int32_t channelCount)
        : mSampleRate(sampleRate), mChannelCount(channelCount) {
        resize();
    }

    void reset() {
        std::fill(mBuffer.begin(), mBuffer.end(), 0.0f);
        mIndex = 0;
    }

    void setMix(float mix) {
        mMix = std::clamp(mix, 0.0f, 1.0f);
        if (mMix <= 0.0f) {
            reset();
        }
    }

    float process(float input, int32_t channel) {
        if (mMix <= 0.0f || mDelayFrames <= 0) {
            return input;
        }
        const int32_t tapOffset = mTapOffsets[static_cast<size_t>(channel) % mTapOffsets.size()];
        int32_t readIndex = mIndex - tapOffset;
        if (readIndex < 0) {
            readIndex += mDelayFrames;
        }
        const size_t writeOffset = static_cast<size_t>(mIndex * mChannelCount + channel);
        const size_t readOffset = static_cast<size_t>(readIndex * mChannelCount + channel);
        const float delayed = mBuffer[readOffset];
        mBuffer[writeOffset] = input + delayed * 0.45f;
        return input + delayed * mMix;
    }

    void advanceFrame() {
        if (mMix <= 0.0f || mDelayFrames <= 0) {
            return;
        }
        mIndex += 1;
        if (mIndex >= mDelayFrames) {
            mIndex = 0;
        }
    }

private:
    void resize() {
        mDelayFrames = std::max(1, mSampleRate * 5 / 2);
        mBuffer.assign(static_cast<size_t>(mDelayFrames * mChannelCount), 0.0f);
        mTapOffsets = {
            std::max(1, mSampleRate * 97 / 1000),
            std::max(1, mSampleRate * 131 / 1000)
        };
    }

    int32_t mSampleRate = 44100;
    int32_t mChannelCount = 2;
    int32_t mDelayFrames = 0;
    int32_t mIndex = 0;
    float mMix = 0.0f;
    std::vector<int32_t> mTapOffsets;
    std::vector<float> mBuffer;
};

class CathedralReverb {
public:
    CathedralReverb(int32_t sampleRate, int32_t channelCount)
        : mSampleRate(sampleRate), mChannelCount(channelCount) {
        resize();
        buildTaps();
    }

    void reset() {
        std::fill(mBuffer.begin(), mBuffer.end(), 0.0f);
        mIndex = 0;
    }

    void setActive(bool active) {
        if (mActive == active) {
            return;
        }
        mActive = active;
        reset();
    }

    float processWet(float input, int32_t channel) {
        if (!mActive || mDelayFrames <= 1) {
            return 0.0f;
        }
        const int32_t safeChannel = channel % std::max(1, mChannelCount);
        float wet = 0.0f;
        const auto& taps = mTaps[static_cast<size_t>(safeChannel) % mTaps.size()];
        for (const Tap& tap : taps) {
            int32_t readIndex = mIndex - tap.offset;
            if (readIndex < 0) {
                readIndex += mDelayFrames;
            }
            const size_t readOffset =
                static_cast<size_t>(readIndex * mChannelCount + safeChannel);
            wet += mBuffer[readOffset] * tap.gain;
        }
        const size_t writeOffset = static_cast<size_t>(mIndex * mChannelCount + safeChannel);
        mBuffer[writeOffset] = input;
        return wet;
    }

    void advanceFrame() {
        if (!mActive || mDelayFrames <= 1) {
            return;
        }
        mIndex += 1;
        if (mIndex >= mDelayFrames) {
            mIndex = 0;
        }
    }

private:
    struct Tap {
        int32_t offset = 1;
        float gain = 0.0f;
    };

    void resize() {
        mDelayFrames = std::max(
            1,
            static_cast<int32_t>(std::floor(
                static_cast<float>(mSampleRate) * kCathedralReverbSeconds)));
        mBuffer.assign(static_cast<size_t>(mDelayFrames * mChannelCount), 0.0f);
        mTaps.resize(static_cast<size_t>(std::max(1, mChannelCount)));
    }

    static float nextRandom(uint32_t& seed) {
        seed += 0x6d2b79f5u;
        uint32_t x = seed;
        x = (x ^ (x >> 15u)) * (x | 1u);
        x ^= x + ((x ^ (x >> 7u)) * (x | 61u));
        return static_cast<float>((x ^ (x >> 14u)) & 0x00ffffffu) /
               static_cast<float>(0x01000000u);
    }

    void buildTaps() {
        const float scale = 1.0f / std::sqrt(static_cast<float>(kCathedralTapCount));
        for (int32_t channel = 0; channel < static_cast<int32_t>(mTaps.size()); channel += 1) {
            auto& taps = mTaps[static_cast<size_t>(channel)];
            taps.clear();
            taps.reserve(static_cast<size_t>(kCathedralTapCount));
            uint32_t seed = 123456789u + static_cast<uint32_t>(channel) * 1013904223u;
            for (int32_t index = 0; index < kCathedralTapCount; index += 1) {
                const float jitter = nextRandom(seed) * 0.85f;
                const float position =
                    (static_cast<float>(index) + jitter) /
                    static_cast<float>(kCathedralTapCount);
                const int32_t offset = std::clamp(
                    static_cast<int32_t>(std::floor(
                        position * static_cast<float>(mDelayFrames - 1))) + 1,
                    1,
                    std::max(1, mDelayFrames - 1));
                const float t = static_cast<float>(offset) / static_cast<float>(mDelayFrames);
                const float decay = std::pow(1.0f - t, kCathedralReverbDecay);
                const float noise = nextRandom(seed) * 2.0f - 1.0f;
                taps.push_back({offset, noise * decay * scale});
            }
        }
    }

    int32_t mSampleRate = 44100;
    int32_t mChannelCount = 2;
    int32_t mDelayFrames = 0;
    int32_t mIndex = 0;
    bool mActive = false;
    std::vector<float> mBuffer;
    std::vector<std::vector<Tap>> mTaps;
};

class OboePlayer : public oboe::AudioStreamDataCallback,
                   public oboe::AudioStreamErrorCallback {
public:
    OboePlayer(int32_t sampleRate, int32_t channelCount)
        : mSampleRate(sampleRate),
          mChannelCount(channelCount),
          mHighPass(channelCount),
          mToneFilter(channelCount),
          mReverb(sampleRate, channelCount),
          mCathedralReverb(sampleRate, channelCount),
          mMixScratch(static_cast<size_t>(std::max(1, channelCount)), 0.0f) {
        const float rate = static_cast<float>(std::max(1, sampleRate));
        mLimiterAttackCoeff = std::exp(-1.0f / (kLimiterAttackSeconds * rate));
        mLimiterReleaseCoeff = std::exp(-1.0f / (kLimiterReleaseSeconds * rate));
    }

    bool open() {
        std::lock_guard<std::mutex> lock(mStreamMutex);
        return openLocked();
    }

    void close() {
        std::lock_guard<std::mutex> lock(mStreamMutex);
        closeLocked();
    }

    void play() {
        std::lock_guard<std::mutex> lock(mStreamMutex);
        if (!ensureStreamLocked()) {
            mIsPlaying.store(false);
            return;
        }
        auto result = mStream->requestStart();
        if (result != oboe::Result::OK) {
            std::string failure = describeStreamLocked("requestStart", result);
            closeLocked();
            const std::string reopenFailure = openStreamLocked();
            if (reopenFailure.empty()) {
                result = mStream->requestStart();
                if (result != oboe::Result::OK) {
                    failure += "; retry " + describeStreamLocked("requestStart", result);
                }
            } else {
                failure += "; retry " + reopenFailure;
            }
            if (result != oboe::Result::OK) {
                // Some devices grant a fast-path (MMAP) stream that is already
                // disconnected and stays that way across reopen, while the
                // plain mixer path still works. Last resort: a plain stream,
                // even though the preferred open succeeded.
                closeLocked();
                const auto fallbackOpen = tryOpenLocked(oboe::PerformanceMode::None);
                if (fallbackOpen == oboe::Result::OK) {
                    result = mStream->requestStart();
                    if (result != oboe::Result::OK) {
                        failure += "; fallback " + describeStreamLocked("requestStart", result);
                    } else {
                        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                                            "%s; started on fallback stream (PerformanceMode::None)",
                                            failure.c_str());
                    }
                } else {
                    mStream.reset();
                    failure += "; fallback " + describeStreamLocked("open(None)", fallbackOpen);
                }
            }
            if (result != oboe::Result::OK) {
                setLastStartFailureLocked(std::move(failure));
            }
        }
        mIsPlaying.store(result == oboe::Result::OK);
        if (result == oboe::Result::OK) {
            mLastStartFailure.clear();
        }
    }

    // Human-readable reason for the most recent play() that left the player
    // stopped, or empty when the last play() succeeded. Read from the Java
    // side so the failure reason reaches crash reporting instead of only
    // logcat.
    std::string lastStartFailure() {
        std::lock_guard<std::mutex> lock(mStreamMutex);
        return mLastStartFailure;
    }

    void pause() {
        std::lock_guard<std::mutex> lock(mStreamMutex);
        if (mStream) {
            auto result = mStream->requestPause();
            if (result != oboe::Result::OK) {
                closeLocked();
            }
        }
        clearPromotedJumpEvent();
        mIsPlaying.store(false);
    }

    void stop() {
        std::lock_guard<std::mutex> lock(mStreamMutex);
        if (mStream) {
            auto result = mStream->requestStop();
            if (result != oboe::Result::OK) {
                closeLocked();
            }
        }
        mReadFrame.store(0.0);
        mAudioFrame.store(0);
        mJumpAtSourceFrame.store(0.0);
        mJumpToFrame.store(0.0);
        mHasJump.store(false);
        clearPromotedJumpEvent();
        cancelCowbellHits();
        clearAnchorJump();
        resetDspState();
        mIsPlaying.store(false);
    }

    void loadPcm(std::vector<int16_t>&& data) {
        {
            std::lock_guard<std::mutex> lock(mDataMutex);
            mAudioData = std::make_shared<const std::vector<int16_t>>(std::move(data));
            mEightBitAudioData.clear();
            mEightBitAudioData.shrink_to_fit();
            mSwingAudioData.reset();
            syncEightBitBufferLocked();
            mTotalFrames =
                static_cast<int64_t>(mAudioData->size() / static_cast<size_t>(mChannelCount));
            mCowbellHits.clear();
        }
        mLoopEnabled.store(false);
        mReadFrame.store(0.0);
        mAudioFrame.store(0);
        mHasJump.store(false);
        clearPromotedJumpEvent();
        clearAnchorJump();
        resetDspState();
    }

    // Peak magnitude of the first channel per bin across the loaded audio, for
    // drawing a waveform of a linear buffer.
    // Scans a snapshot of the buffer so the audio callback, which takes the same
    // mutex, is never held up for the whole pass. Bin edges are proportional so
    // every frame lands in a bin.
    std::vector<float> computePeaks(size_t bins) {
        std::vector<float> peaks(bins, 0.0f);
        if (bins == 0) return peaks;
        std::shared_ptr<const std::vector<int16_t>> snapshot;
        size_t channels = 1;
        {
            std::lock_guard<std::mutex> lock(mDataMutex);
            snapshot = mAudioData;
            channels = static_cast<size_t>(std::max(1, mChannelCount));
        }
        const std::vector<int16_t>& data = *snapshot;
        const size_t frames = data.size() / channels;
        if (frames == 0) return peaks;
        for (size_t bin = 0; bin < bins; bin += 1) {
            const size_t start = bin * frames / bins;
            const size_t stop = (bin + 1) * frames / bins;
            float peak = 0.0f;
            for (size_t frame = start; frame < stop; frame += 1) {
                peak = std::max(peak, std::fabs(static_cast<float>(data[frame * channels]) / 32768.0f));
            }
            peaks[bin] = peak;
        }
        return peaks;
    }

    // Wraps playback from `endFrame` back to `startFrame` while enabled, for
    // linear buffers that repeat short of their end (a looping Wub Machine
    // remix wraps to its start instead of playing its ending). Cleared
    // whenever new audio is loaded.
    void setLoopRegion(double startSeconds, double endSeconds, bool enabled) {
        const double rate = static_cast<double>(mSampleRate);
        mLoopStartFrame.store(std::max(0.0, startSeconds * rate));
        mLoopEndFrame.store(std::max(0.0, endSeconds * rate));
        mLoopEnabled.store(enabled);
    }

    void setGain(float gain) {
        mGain.store(std::clamp(gain, 0.0f, 1.0f));
    }

    void setDucking(bool active) {
        mDuckingTargetVolume.store(active ? kDuckedVolume : kNormalDuckingVolume);
    }

    void setSpectrumTapEnabled(bool enabled) {
        if (enabled) {
            mSpectrumTapEnabledAt.store(mSpectrumTapWritten.load(std::memory_order_acquire));
        }
        mSpectrumTapEnabled.store(enabled, std::memory_order_release);
    }

    // Copies the latest [frames] tapped mono frames, oldest first; false until that many
    // frames have played since the tap was enabled.
    bool readSpectrumTap(float* out, int32_t frames) const {
        if (frames <= 0 || frames > kSpectrumTapMaxRead) return false;
        const int64_t written = mSpectrumTapWritten.load(std::memory_order_acquire);
        if (written - mSpectrumTapEnabledAt.load() < frames) return false;
        const int64_t start = written - frames;
        for (int32_t i = 0; i < frames; i += 1) {
            out[i] = mSpectrumTap[static_cast<size_t>((start + i) & kSpectrumTapMask)]
                         .load(std::memory_order_relaxed);
        }
        return true;
    }

    void setJukeboxAudioMode(int32_t mode, int32_t intensity) {
        const int32_t sanitizedMode = sanitizeAudioModeCode(mode);
        mAudioModeAndIntensity.store(
            packModeAndIntensity(sanitizedMode, sanitizeIntensity(sanitizedMode, intensity)));
        std::lock_guard<std::mutex> lock(mDataMutex);
        syncEightBitBufferLocked();
    }

    // The source PCM a swing render reads from. Holding the returned pointer
    // keeps the samples alive without blocking the audio callback.
    std::shared_ptr<const std::vector<int16_t>> audioSnapshot() {
        std::lock_guard<std::mutex> lock(mDataMutex);
        return mAudioData;
    }

    // Installs a swung copy rendered from `renderedFrom`. Rejected when the
    // player has since loaded different audio or the copy's length differs
    // from the source: beat times and scheduled jumps are only valid against a
    // buffer shaped exactly like the source. Unlike the 8-bit copy it is
    // expensive to rebuild, so it stays until the audio is replaced.
    bool installSwingBuffer(
        const std::shared_ptr<const std::vector<int16_t>>& renderedFrom,
        std::vector<int16_t>&& data) {
        std::lock_guard<std::mutex> lock(mDataMutex);
        if (renderedFrom != mAudioData || data.size() != mAudioData->size()) {
            return false;
        }
        mSwingAudioData = std::make_shared<const std::vector<int16_t>>(std::move(data));
        return true;
    }

    bool hasSwingBuffer() {
        std::lock_guard<std::mutex> lock(mDataMutex);
        return mSwingAudioData != nullptr;
    }

    // Materializes or frees the 8-bit downsampled buffer to match the active
    // audio mode. The 8-bit buffer is a full second copy of the audio, so it is
    // only built while the EightBit mode is active and released otherwise.
    // Must be called with mDataMutex held.
    void syncEightBitBufferLocked() {
        if (settingsForMode(modeOfPacked(mAudioModeAndIntensity.load())).useEightBitBuffer) {
            if (mEightBitAudioData.empty() && !mAudioData->empty()) {
                mEightBitAudioData =
                    renderEightBitPcm(*mAudioData, mSampleRate, mChannelCount);
            }
        } else if (!mEightBitAudioData.empty()) {
            mEightBitAudioData.clear();
            mEightBitAudioData.shrink_to_fit();
        }
    }

    double getPlaybackRate() const {
        const int32_t packed = mAudioModeAndIntensity.load();
        return settingsForMode(modeOfPacked(packed), intensityOfPacked(packed)).rate;
    }

    void cloneAudioFrom(OboePlayer& source) {
        if (this == &source) return;
        {
            std::scoped_lock lock(mDataMutex, source.mDataMutex);
            mAudioData = source.mAudioData;
            mEightBitAudioData.clear();
            mEightBitAudioData.shrink_to_fit();
            // Only carry the 8-bit copy if this player's mode actually needs it.
            if (settingsForMode(modeOfPacked(mAudioModeAndIntensity.load())).useEightBitBuffer) {
                mEightBitAudioData = source.mEightBitAudioData.empty()
                    ? renderEightBitPcm(*mAudioData, mSampleRate, mChannelCount)
                    : source.mEightBitAudioData;
            }
            mSwingAudioData = source.mSwingAudioData;
            mTotalFrames = source.mTotalFrames;
        }
        mReadFrame.store(0.0);
        mAudioFrame.store(0);
        mJumpAtSourceFrame.store(0.0);
        mJumpToFrame.store(0.0);
        mHasJump.store(false);
        clearPromotedJumpEvent();
        clearAnchorJump();
        resetDspState();
    }

    void seekSeconds(double seconds) {
        const int64_t frame = static_cast<int64_t>(seconds * static_cast<double>(mSampleRate));
        mReadFrame.store(frame < 0 ? 0.0 : static_cast<double>(frame));
        mHasJump.store(false);
        clearPromotedJumpEvent();
        cancelCowbellHits();
        resetDspState();
    }

    void loadCowbellSample(
        int32_t sampleIndex,
        std::vector<int16_t>&& data,
        int32_t sourceSampleRate,
        int32_t sourceChannelCount) {
        if (sampleIndex < 0 || sampleIndex >= kCowbellSampleCount ||
            data.empty() || sourceSampleRate <= 0 || sourceChannelCount <= 0) {
            return;
        }
        std::lock_guard<std::mutex> lock(mDataMutex);
        mCowbellSamples[static_cast<size_t>(sampleIndex)] = {
            std::move(data),
            sourceSampleRate,
            sourceChannelCount
        };
    }

    void scheduleCowbellHit(
        int32_t sampleIndex,
        double targetTimeSeconds,
        float leftVolume,
        float rightVolume) {
        if (sampleIndex < 0 || sampleIndex >= kCowbellSampleCount ||
            !std::isfinite(targetTimeSeconds)) {
            return;
        }
        std::lock_guard<std::mutex> lock(mDataMutex);
        const CowbellSample& sample = mCowbellSamples[static_cast<size_t>(sampleIndex)];
        if (sample.data.empty() || sample.frameCount() <= 0) {
            return;
        }
        mCowbellHits.push_back({
            sampleIndex,
            targetTimeSeconds * static_cast<double>(mSampleRate),
            0.0,
            std::max(0.0f, leftVolume),
            std::max(0.0f, rightVolume),
            false
        });
    }

    void cancelCowbellHits() {
        std::lock_guard<std::mutex> lock(mDataMutex);
        mCowbellHits.clear();
    }

    void cancelPendingCowbellHits() {
        std::lock_guard<std::mutex> lock(mDataMutex);
        mCowbellHits.erase(
            std::remove_if(
                mCowbellHits.begin(),
                mCowbellHits.end(),
                [](const CowbellHit& hit) {
                    return !hit.active;
                }),
            mCowbellHits.end());
    }

    bool scheduleJump(double targetTime, double sourceStartTime) {
        if (!std::isfinite(targetTime) || !std::isfinite(sourceStartTime)) {
            return false;
        }
        const double targetFrameRaw = targetTime * static_cast<double>(mSampleRate);
        const double sourceFrameRaw = sourceStartTime * static_cast<double>(mSampleRate);
        const int64_t targetFrame = static_cast<int64_t>(targetFrameRaw);
        const int64_t sourceFrame = static_cast<int64_t>(sourceFrameRaw);
        {
            std::lock_guard<std::mutex> lock(mDataMutex);
            if (mAudioData->empty() || mTotalFrames <= 0) {
                return false;
            }
            if (targetFrame < 0 || targetFrame >= mTotalFrames) {
                return false;
            }
            if (sourceFrame < 0 ||
                sourceFrameRaw > static_cast<double>(mTotalFrames) + kJumpFrameEpsilon) {
                return false;
            }
        }
        const double currentFrame = mReadFrame.load();
        if (sourceFrameRaw - currentFrame <= kMinJumpScheduleLeadFrames) {
            return false;
        }
        mJumpToFrame.store(static_cast<double>(targetFrame));
        mJumpAtSourceFrame.store(static_cast<double>(sourceFrame));
        mHasJump.store(true);
        return true;
    }

    void cancelScheduledJump() {
        mHasJump.store(false);
        mJumpAtSourceFrame.store(0.0);
        mJumpToFrame.store(0.0);
    }

    bool setAnchorJump(double targetTime, double sourceStartTime) {
        if (!std::isfinite(targetTime) || !std::isfinite(sourceStartTime)) {
            return false;
        }
        const double targetFrameRaw = targetTime * static_cast<double>(mSampleRate);
        const double sourceFrameRaw = sourceStartTime * static_cast<double>(mSampleRate);
        const int64_t targetFrame = static_cast<int64_t>(targetFrameRaw);
        const int64_t sourceFrame = static_cast<int64_t>(sourceFrameRaw);
        {
            std::lock_guard<std::mutex> lock(mDataMutex);
            if (mAudioData->empty() || mTotalFrames <= 0) {
                return false;
            }
            if (targetFrame < 0 || targetFrame >= mTotalFrames) {
                return false;
            }
            if (sourceFrame < 0 ||
                sourceFrameRaw > static_cast<double>(mTotalFrames) + kJumpFrameEpsilon) {
                return false;
            }
        }
        mAnchorJumpToFrame.store(static_cast<double>(targetFrame));
        mAnchorJumpAtSourceFrame.store(static_cast<double>(sourceFrame));
        mHasAnchorJump.store(true);
        return true;
    }

    void clearAnchorJump() {
        mHasAnchorJump.store(false);
        mAnchorJumpAtSourceFrame.store(0.0);
        mAnchorJumpToFrame.store(0.0);
    }

    bool consumeJumpEvent(double* sourceStartTime, double* targetTime) {
        if (!sourceStartTime || !targetTime) {
            return false;
        }
        std::lock_guard<std::mutex> lock(mDataMutex);
        if (!mHasPromotedJump.exchange(false)) {
            return false;
        }
        const double sampleRate = static_cast<double>(mSampleRate);
        *sourceStartTime = mPromotedJumpAtSourceFrame.load() / sampleRate;
        *targetTime = mPromotedJumpToFrame.load() / sampleRate;
        return true;
    }

    double getCurrentTimeSeconds() const {
        const double frame = mReadFrame.load();
        return frame / static_cast<double>(mSampleRate);
    }

    double getAudioTimeSeconds() const {
        const int64_t frame = mAudioFrame.load();
        return static_cast<double>(frame) / static_cast<double>(mSampleRate);
    }

    bool isPlaying() const {
        return mIsPlaying.load();
    }

    bool hasAudio() const {
        return mTotalFrames > 0 && !mAudioData->empty();
    }

    int64_t getTotalFrames() const {
        return mTotalFrames;
    }

    int32_t getSampleRate() const {
        return mSampleRate;
    }

    int32_t getChannelCount() const {
        return mChannelCount;
    }

    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream*,
        void* audioData,
        int32_t numFrames) override {
        auto* output = static_cast<int16_t*>(audioData);
        double currentFrame = mReadFrame.load();
        int64_t audioFrame = mAudioFrame.load();

        currentFrame = renderFrames(output, currentFrame, numFrames);
        audioFrame += numFrames;
        if (mSpectrumTapEnabled.load(std::memory_order_acquire)) {
            writeSpectrumTap(output, numFrames);
        }

        mReadFrame.store(currentFrame);
        mAudioFrame.store(audioFrame);
        return oboe::DataCallbackResult::Continue;
    }

    // Pull-driven render for offline export. Runs the same pipeline as the
    // stream callback and advances the same read/audio clocks; only used on
    // handles created without a stream.
    void renderOffline(int16_t* output, int32_t frames) {
        double currentFrame = mReadFrame.load();
        currentFrame = renderFrames(output, currentFrame, frames);
        mReadFrame.store(currentFrame);
        mAudioFrame.store(mAudioFrame.load() + frames);
    }

    void onErrorAfterClose(
        oboe::AudioStream*,
        oboe::Result error) override {
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "Audio stream closed with error: %s",
                            oboe::convertToText(error));
        const bool wasPlaying = mIsPlaying.load();
        if (open()) {
            if (wasPlaying && mStream) {
                auto result = mStream->requestStart();
                mIsPlaying.store(result == oboe::Result::OK);
            }
        } else {
            mIsPlaying.store(false);
        }
    }

private:
    void setLastStartFailureLocked(std::string reason) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "%s", reason.c_str());
        mLastStartFailure = std::move(reason);
    }

    // The stream's own getters echo the requested configuration (Oboe's
    // conversion wrapper hides the device-side values), so rate/channels are
    // reported from the request and labelled as such.
    std::string describeStreamLocked(const char* step, oboe::Result result) const {
        std::string text = std::string(step) + " failed: " + oboe::convertToText(result) +
                           " (req rate=" + std::to_string(mSampleRate) +
                           " req channels=" + std::to_string(mChannelCount);
        if (mStream) {
            text += " api=" + std::string(oboe::convertToText(mStream->getAudioApi())) +
                    " perf=" + oboe::convertToText(mStream->getPerformanceMode()) +
                    " state=" + oboe::convertToText(mStream->getState()) +
                    " device=" + std::to_string(mStream->getDeviceId());
        }
        text += ")";
        return text;
    }

    oboe::Result tryOpenLocked(oboe::PerformanceMode performanceMode) {
        oboe::AudioStreamBuilder builder;
        builder.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(performanceMode)
            ->setSharingMode(oboe::SharingMode::Shared)
            ->setUsage(oboe::Usage::Media)
            ->setContentType(oboe::ContentType::Music)
            ->setPackageName(kPackageName)
            ->setAttributionTag(kPlaybackAttributionTag)
            ->setSampleRate(mSampleRate)
            ->setChannelCount(mChannelCount)
            ->setFormat(oboe::AudioFormat::I16)
            // The callback always sees source-rate frames in the source
            // channel layout and I16; Oboe converts to whatever the device
            // supports (sample-rate conversion is on by default; format and
            // channel conversion are opt-in and would otherwise fail the open
            // on devices that reject the requested layout).
            ->setFormatConversionAllowed(true)
            ->setChannelConversionAllowed(true)
            ->setDataCallback(this)
            ->setErrorCallback(this);
        return builder.openStream(mStream);
    }

    // Opens the stream, returning an empty string on success or the reason
    // both attempts failed. Low-latency is preferred; the fallback is a plain
    // stream so a HAL that refuses the low-latency path still produces audio.
    std::string openStreamLocked() {
        auto result = tryOpenLocked(oboe::PerformanceMode::LowLatency);
        std::string failure;
        if (result != oboe::Result::OK) {
            mStream.reset();
            failure = describeStreamLocked("open(LowLatency)", result);
            result = tryOpenLocked(oboe::PerformanceMode::None);
        }
        if (result != oboe::Result::OK) {
            mStream.reset();
            return failure + "; " + describeStreamLocked("open(None)", result);
        }
        if (!failure.empty()) {
            __android_log_print(ANDROID_LOG_WARN, kLogTag,
                                "%s; opened fallback stream (PerformanceMode::None)",
                                failure.c_str());
        }
        const int32_t burst = mStream->getFramesPerBurst();
        if (burst > 0) {
            mStream->setBufferSizeInFrames(burst * 2);
        }
        return std::string();
    }

    bool openLocked() {
        const std::string failure = openStreamLocked();
        if (!failure.empty()) {
            setLastStartFailureLocked(failure);
            return false;
        }
        return true;
    }

    void closeLocked() {
        if (mStream) {
            mStream->requestStop();
            mStream->close();
            mStream.reset();
        }
    }

    bool ensureStreamLocked() {
        if (!mStream) {
            return openLocked();
        }
        const auto state = mStream->getState();
        if (state == oboe::StreamState::Closed ||
            state == oboe::StreamState::Disconnected) {
            closeLocked();
            return openLocked();
        }
        return true;
    }

    double renderFrames(int16_t* output, double startFrame, int32_t frames) {
        const int32_t channels = mChannelCount;
        std::lock_guard<std::mutex> dspLock(mDspMutex);
        const AudioModeSettings settings = updateDspModeIfNeeded();
        // Settings are fixed for the whole callback, so the routing decision is
        // made once here rather than per frame. Modes that bypass the limiter
        // leave the envelope parked at zero so they never start ducked.
        const bool limiterActive = audioModeNeedsLimiter(settings);
        if (!limiterActive) {
            mLimiterEnvelope = 0.0f;
        }
        double sourceFrame = startFrame;

        if (frames <= 0) return sourceFrame;

        std::lock_guard<std::mutex> lock(mDataMutex);
        const std::vector<int16_t>& audioData =
            settings.useEightBitBuffer && !mEightBitAudioData.empty()
                ? mEightBitAudioData
                : settings.useSwingBuffer && mSwingAudioData
                    ? *mSwingAudioData
                    : *mAudioData;
        const int64_t totalFrames =
            static_cast<int64_t>(audioData.size() / static_cast<size_t>(channels));
        const double loopStart = mLoopStartFrame.load();
        const double loopEnd = mLoopEndFrame.load();
        const double loopSpan = loopEnd - loopStart;
        const bool loopActive = mLoopEnabled.load() && loopSpan > 0.0;
        for (int32_t frame = 0; frame < frames; frame += 1) {
            sourceFrame = applyScheduledJump(sourceFrame);
            if (loopActive && sourceFrame >= loopEnd) {
                sourceFrame = loopStart + std::fmod(sourceFrame - loopStart, loopSpan);
            }
            const float outputGain = mGain.load() * nextDuckingVolume();
            if (sourceFrame >= static_cast<double>(totalFrames) || audioData.empty()) {
                std::fill(output, output + channels, 0);
                if (limiterActive) {
                    mLimiterEnvelope *= mLimiterReleaseCoeff;
                }
                output += channels;
                sourceFrame += settings.rate;
                advanceDspFrame(settings);
                continue;
            }

            const int64_t frame0 = static_cast<int64_t>(std::floor(sourceFrame));
            const int64_t frame1 = std::min<int64_t>(frame0 + 1, totalFrames - 1);
            const float frac = static_cast<float>(sourceFrame - static_cast<double>(frame0));
            prepareCowbellHitsForFrame(sourceFrame);
            // The scratch buffer holds the music path only. The cowbell overlay
            // is deliberately kept out of it so it never drives the limiter.
            float* music = mMixScratch.data();
            float framePeak = 0.0f;
            for (int32_t channel = 0; channel < channels; channel += 1) {
                const size_t offset0 = static_cast<size_t>(frame0 * channels + channel);
                const size_t offset1 = static_cast<size_t>(frame1 * channels + channel);
                const float s0 = static_cast<float>(audioData[offset0]) / 32768.0f;
                const float s1 = static_cast<float>(audioData[offset1]) / 32768.0f;
                float sample = s0 + (s1 - s0) * frac;
                sample = processDspSample(sample, channel, settings);
                music[channel] = sample * outputGain;
                if (limiterActive) {
                    framePeak = std::max(framePeak, std::fabs(music[channel]));
                }
            }
            // Linked peak limiter: one gain across channels so the stereo image
            // holds still, and unity gain whenever the music stays within full
            // scale, so even limited modes are transparent below 0 dBFS.
            float limiterGain = 1.0f;
            if (limiterActive) {
                const float coeff = framePeak > mLimiterEnvelope ? mLimiterAttackCoeff
                                                                 : mLimiterReleaseCoeff;
                mLimiterEnvelope = coeff * mLimiterEnvelope + (1.0f - coeff) * framePeak;
                if (mLimiterEnvelope > 1.0f) {
                    limiterGain = 1.0f / mLimiterEnvelope;
                }
            }
            // Cowbell is summed after the limiter on purpose: routing it through
            // ducked the whole mix ~3.5 dB per hit with a 250 ms tail, which
            // reads as the cowbell getting quieter. The clamp below is all the
            // ceiling a ~20 ms percussive transient gets, and that is the sound.
            for (int32_t channel = 0; channel < channels; channel += 1) {
                output[channel] = floatToInt16(
                    music[channel] * limiterGain +
                    cowbellSampleForChannel(channel, channels));
            }
            advanceCowbellHits();
            applyPan(output, channels, settings);
            output += channels;
            sourceFrame += settings.rate;
            advanceDspFrame(settings);
        }
        return sourceFrame;
    }

    // Audio thread: downmixes the callback's final output into the spectrum ring.
    void writeSpectrumTap(const int16_t* output, int32_t frames) {
        const int32_t channels = std::max(1, mChannelCount);
        const float scale = 1.0f / (32768.0f * static_cast<float>(channels));
        int64_t written = mSpectrumTapWritten.load(std::memory_order_relaxed);
        for (int32_t frame = 0; frame < frames; frame += 1) {
            int32_t sum = 0;
            for (int32_t channel = 0; channel < channels; channel += 1) {
                sum += output[frame * channels + channel];
            }
            mSpectrumTap[static_cast<size_t>(written & kSpectrumTapMask)].store(
                static_cast<float>(sum) * scale, std::memory_order_relaxed);
            written += 1;
        }
        mSpectrumTapWritten.store(written, std::memory_order_release);
    }

    void prepareCowbellHitsForFrame(double sourceFrame) {
        for (CowbellHit& hit : mCowbellHits) {
            if (!hit.active && sourceFrame >= hit.targetSourceFrame) {
                hit.active = true;
                hit.sampleFrame = 0.0;
            }
        }
    }

    float cowbellSampleForChannel(int32_t outputChannel, int32_t outputChannels) const {
        float mixed = 0.0f;
        for (const CowbellHit& hit : mCowbellHits) {
            if (!hit.active) continue;
            const CowbellSample& sample = mCowbellSamples[static_cast<size_t>(hit.sampleIndex)];
            const int64_t sampleFrames = sample.frameCount();
            if (sampleFrames <= 0 || hit.sampleFrame >= static_cast<double>(sampleFrames)) {
                continue;
            }
            const int64_t frame0 = static_cast<int64_t>(std::floor(hit.sampleFrame));
            const int64_t frame1 = std::min<int64_t>(frame0 + 1, sampleFrames - 1);
            const float frac = static_cast<float>(hit.sampleFrame - static_cast<double>(frame0));
            const int32_t sampleChannel = resolveCowbellSampleChannel(
                sample.channelCount,
                outputChannel,
                outputChannels);
            const size_t offset0 =
                static_cast<size_t>(frame0 * sample.channelCount + sampleChannel);
            const size_t offset1 =
                static_cast<size_t>(frame1 * sample.channelCount + sampleChannel);
            const float s0 = static_cast<float>(sample.data[offset0]) / 32768.0f;
            const float s1 = static_cast<float>(sample.data[offset1]) / 32768.0f;
            const float value = s0 + (s1 - s0) * frac;
            mixed += value * cowbellVolumeForChannel(hit, outputChannel, outputChannels);
        }
        return mixed;
    }

    int32_t resolveCowbellSampleChannel(
        int32_t sampleChannels,
        int32_t outputChannel,
        int32_t outputChannels) const {
        if (sampleChannels <= 1) return 0;
        if (outputChannels <= 1) {
            return 0;
        }
        return std::clamp(outputChannel, 0, sampleChannels - 1);
    }

    float cowbellVolumeForChannel(
        const CowbellHit& hit,
        int32_t outputChannel,
        int32_t outputChannels) const {
        if (outputChannels <= 1) {
            return (hit.leftVolume + hit.rightVolume) * 0.5f;
        }
        return outputChannel == 0 ? hit.leftVolume : hit.rightVolume;
    }

    void advanceCowbellHits() {
        for (CowbellHit& hit : mCowbellHits) {
            if (!hit.active) continue;
            const CowbellSample& sample = mCowbellSamples[static_cast<size_t>(hit.sampleIndex)];
            hit.sampleFrame += static_cast<double>(sample.sampleRate) /
                               static_cast<double>(mSampleRate);
        }
        mCowbellHits.erase(
            std::remove_if(
                mCowbellHits.begin(),
                mCowbellHits.end(),
                [this](const CowbellHit& hit) {
                    if (!hit.active) return false;
                    const CowbellSample& sample =
                        mCowbellSamples[static_cast<size_t>(hit.sampleIndex)];
                    return hit.sampleFrame >= static_cast<double>(sample.frameCount());
                }),
            mCowbellHits.end());
    }

    float nextDuckingVolume() {
        const float target = mDuckingTargetVolume.load();
        mCurrentDuckingVolume += (target - mCurrentDuckingVolume) * kDuckingRampSpeed;
        return mCurrentDuckingVolume;
    }

    double applyScheduledJump(double sourceFrame) {
        if (mHasJump.load()) {
            const double jumpAt = mJumpAtSourceFrame.load();
            if (sourceFrame + kJumpFrameEpsilon >= jumpAt) {
                mHasJump.store(false);
                if (sourceFrame - jumpAt <= kMaxLateJumpFrames) {
                    const double targetFrame = mJumpToFrame.load();
                    publishJumpEvent(jumpAt, targetFrame);
                    return targetFrame;
                }
            }
        }
        if (mHasAnchorJump.load()) {
            const double anchorJumpAt = mAnchorJumpAtSourceFrame.load();
            if (sourceFrame + kJumpFrameEpsilon >= anchorJumpAt &&
                sourceFrame - anchorJumpAt <= kMaxLateJumpFrames) {
                mHasJump.store(false);
                const double targetFrame = mAnchorJumpToFrame.load();
                publishJumpEvent(anchorJumpAt, targetFrame);
                return targetFrame;
            }
        }
        return sourceFrame;
    }

    void publishJumpEvent(double sourceFrame, double targetFrame) {
        mPromotedJumpAtSourceFrame.store(sourceFrame);
        mPromotedJumpToFrame.store(targetFrame);
        mHasPromotedJump.store(true);
    }

    void clearPromotedJumpEvent() {
        mHasPromotedJump.store(false);
        mPromotedJumpAtSourceFrame.store(0.0);
        mPromotedJumpToFrame.store(0.0);
    }

    AudioModeSettings updateDspModeIfNeeded() {
        const int32_t packed = mAudioModeAndIntensity.load();
        const int32_t mode = sanitizeAudioModeCode(modeOfPacked(packed));
        const int32_t intensity = sanitizeIntensity(mode, intensityOfPacked(packed));
        if (mode == modeOfPacked(mConfiguredModeAndIntensity) &&
            intensity == intensityOfPacked(mConfiguredModeAndIntensity)) {
            return mConfiguredSettings;
        }
        const bool modeChanged = mode != modeOfPacked(mConfiguredModeAndIntensity);
        mConfiguredModeAndIntensity = packModeAndIntensity(mode, intensity);
        mConfiguredSettings = settingsForMode(mode, intensity);
        // An intensity-only change retunes the running graph in place; a full
        // reset here would audibly cut reverb tails mid-playback.
        if (modeChanged) {
            resetDspStateLocked();
        }
        if (mConfiguredSettings.highPassFrequency > 0.0f) {
            mHighPass.configure(
                BiquadFilter::Type::HighPass,
                mConfiguredSettings.highPassFrequency,
                mSampleRate);
        }
        if (mConfiguredSettings.lowPassFrequency > 0.0f) {
            mToneFilter.configure(
                mConfiguredSettings.useBandPass ? BiquadFilter::Type::BandPass
                                                 : BiquadFilter::Type::LowPass,
                mConfiguredSettings.lowPassFrequency,
                mSampleRate);
        }
        mReverb.setMix(mConfiguredSettings.cathedralReverb ? 0.0f : mConfiguredSettings.reverbMix);
        mCathedralReverb.setActive(mConfiguredSettings.cathedralReverb);
        return mConfiguredSettings;
    }

    float processDspSample(float input, int32_t channel, const AudioModeSettings& settings) {
        float sample = input;
        if (settings.bitCrush) {
            sample = quantizeEightBitSample(sample);
        }
        if (settings.highPassFrequency > 0.0f) {
            sample = mHighPass.process(sample, channel);
        }
        if (settings.lowPassFrequency > 0.0f) {
            sample = mToneFilter.process(sample, channel);
        }
        if (settings.cathedralReverb) {
            const float wet = mCathedralReverb.processWet(sample, channel);
            return sample * settings.dryMix + wet * settings.reverbMix;
        }
        if (settings.reverbMix > 0.0f) {
            sample = mReverb.process(sample, channel);
        }
        return sample;
    }

    void advanceDspFrame(const AudioModeSettings& settings) {
        if (settings.cathedralReverb) {
            mCathedralReverb.advanceFrame();
        } else {
            mReverb.advanceFrame();
        }
    }

    void applyPan(int16_t* frame, int32_t channels, const AudioModeSettings& settings) {
        if (!settings.pan || channels < 2) {
            return;
        }
        const float pan = std::sin(static_cast<float>(mPanAngle));
        const float angle = (pan + 1.0f) * static_cast<float>(kPi) * 0.25f;
        const float leftGain = std::cos(angle);
        const float rightGain = std::sin(angle);
        frame[0] = floatToInt16(static_cast<float>(frame[0]) / 32768.0f * leftGain);
        frame[1] = floatToInt16(static_cast<float>(frame[1]) / 32768.0f * rightGain);
        mPanAngle += kPanRadiansPerSecond / static_cast<double>(mSampleRate);
        if (mPanAngle > kPi * 2.0) {
            mPanAngle -= kPi * 2.0;
        }
    }

    int16_t floatToInt16(float sample) {
        return floatToInt16Sample(sample);
    }

    void resetDspState() {
        std::lock_guard<std::mutex> lock(mDspMutex);
        resetDspStateLocked();
    }

    void resetDspStateLocked() {
        mHighPass.reset();
        mToneFilter.reset();
        mReverb.reset();
        mCathedralReverb.reset();
        mPanAngle = 0.0;
        mLimiterEnvelope = 0.0f;
    }

    int32_t mSampleRate = 44100;
    int32_t mChannelCount = 2;
    std::shared_ptr<oboe::AudioStream> mStream;
    std::string mLastStartFailure;
    std::mutex mStreamMutex;
    // Immutable once loaded and never null, so players cloned from one
    // another and in-flight swing renders share the samples without copying.
    std::shared_ptr<const std::vector<int16_t>> mAudioData =
        std::make_shared<const std::vector<int16_t>>();
    std::vector<int16_t> mEightBitAudioData;
    // Swung copy of mAudioData, or null until one is installed.
    std::shared_ptr<const std::vector<int16_t>> mSwingAudioData;
    std::vector<CowbellSample> mCowbellSamples =
        std::vector<CowbellSample>(static_cast<size_t>(kCowbellSampleCount));
    std::vector<CowbellHit> mCowbellHits;
    std::mutex mDataMutex;
    int64_t mTotalFrames = 0;
    std::atomic<double> mReadFrame{0.0};
    std::atomic<int64_t> mAudioFrame{0};
    std::atomic<double> mJumpAtSourceFrame{0.0};
    std::atomic<double> mJumpToFrame{0.0};
    std::atomic<bool> mHasJump{false};
    std::atomic<double> mAnchorJumpAtSourceFrame{0.0};
    std::atomic<double> mAnchorJumpToFrame{0.0};
    std::atomic<bool> mHasAnchorJump{false};
    std::atomic<double> mPromotedJumpAtSourceFrame{0.0};
    std::atomic<double> mPromotedJumpToFrame{0.0};
    std::atomic<bool> mHasPromotedJump{false};
    std::atomic<bool> mIsPlaying{false};
    std::atomic<bool> mLoopEnabled{false};
    std::atomic<double> mLoopStartFrame{0.0};
    std::atomic<double> mLoopEndFrame{0.0};
    std::atomic<float> mGain{1.0f};
    std::atomic<float> mDuckingTargetVolume{kNormalDuckingVolume};
    float mCurrentDuckingVolume = kNormalDuckingVolume;
    std::atomic<int32_t> mAudioModeAndIntensity{
        packModeAndIntensity(static_cast<int32_t>(AudioMode::Off), kDefaultIntensity)};
    int32_t mConfiguredModeAndIntensity = -1;
    AudioModeSettings mConfiguredSettings;
    std::mutex mDspMutex;
    BiquadFilter mHighPass;
    BiquadFilter mToneFilter;
    SimpleReverb mReverb;
    CathedralReverb mCathedralReverb;
    double mPanAngle = 0.0;
    float mLimiterEnvelope = 0.0f;
    float mLimiterAttackCoeff = 0.0f;
    float mLimiterReleaseCoeff = 0.0f;
    std::vector<float> mMixScratch;
    std::atomic<bool> mSpectrumTapEnabled{false};
    std::atomic<int64_t> mSpectrumTapWritten{0};
    std::atomic<int64_t> mSpectrumTapEnabledAt{0};
    std::array<std::atomic<float>, kSpectrumTapFrames> mSpectrumTap{};
};

OboePlayer* toPlayer(jlong handle) {
    return reinterpret_cast<OboePlayer*>(handle);
}

// A swing render in flight. It owns everything the render reads, so the
// player it was started from may load other audio or be released meanwhile.
struct SwingRenderJob {
    std::shared_ptr<const std::vector<int16_t>> source;
    int32_t sampleRate = 44100;
    int32_t channelCount = 2;
    std::vector<fj::SwingSegment> segments;
    std::vector<int16_t> output;
    bool rendered = false;
};

constexpr jsize kSwingSegmentFieldCount = 4;

SwingRenderJob* toSwingJob(jlong handle) {
    return reinterpret_cast<SwingRenderJob*>(handle);
}

// A Wub Machine render in flight. Like a swing job it owns the source it
// reads; its output is a new buffer that a different player loads.
struct WubRenderJob {
    std::shared_ptr<const std::vector<int16_t>> source;
    int32_t sampleRate = 44100;
    int32_t channelCount = 2;
    fj::WubRenderRequest request;
    std::vector<fj::WubSample> samples;
    std::vector<int16_t> output;
    bool rendered = false;
};

constexpr jsize kWubSliceFieldCount = 3;

WubRenderJob* toWubJob(jlong handle) {
    return reinterpret_cast<WubRenderJob*>(handle);
}

std::vector<jint> readIntArray(JNIEnv* env, jintArray array) {
    std::vector<jint> values;
    if (!array) return values;
    const jsize length = env->GetArrayLength(array);
    values.resize(static_cast<size_t>(std::max<jsize>(0, length)));
    if (length > 0) env->GetIntArrayRegion(array, 0, length, values.data());
    return values;
}

std::vector<jfloat> readFloatArray(JNIEnv* env, jfloatArray array) {
    std::vector<jfloat> values;
    if (!array) return values;
    const jsize length = env->GetArrayLength(array);
    values.resize(static_cast<size_t>(std::max<jsize>(0, length)));
    if (length > 0) env->GetFloatArrayRegion(array, 0, length, values.data());
    return values;
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeCreatePlayer(
    JNIEnv*, jobject, jint sampleRate, jint channelCount) {
    auto* player = new OboePlayer(sampleRate, channelCount);
    if (!player->open()) {
        delete player;
        return 0;
    }
    return reinterpret_cast<jlong>(player);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeCreateOfflinePlayer(
    JNIEnv*, jobject, jint sampleRate, jint channelCount) {
    // No stream is opened: offline handles are pumped through
    // nativeRenderOffline and must never own an audio device.
    return reinterpret_cast<jlong>(new OboePlayer(sampleRate, channelCount));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeRenderOffline(
    JNIEnv* env, jobject, jlong handle, jshortArray buffer, jint frames) {
    auto* player = toPlayer(handle);
    if (!player || !buffer || frames <= 0) return 0;
    const int32_t channels = player->getChannelCount();
    if (channels <= 0) return 0;
    const jsize capacity = env->GetArrayLength(buffer);
    const int32_t maxFrames = static_cast<int32_t>(capacity / channels);
    const int32_t toRender = std::min(frames, maxFrames);
    if (toRender <= 0) return 0;
    std::vector<int16_t> scratch(
        static_cast<size_t>(toRender) * static_cast<size_t>(channels));
    player->renderOffline(scratch.data(), toRender);
    env->SetShortArrayRegion(buffer, 0, toRender * channels, scratch.data());
    return toRender;
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeLoadPcm(
    JNIEnv* env, jobject, jlong handle, jbyteArray data, jint length) {
    auto* player = toPlayer(handle);
    if (!player || !data || length <= 0) return;
    // The backing array may be larger than the valid PCM range, so honour the
    // explicit length and only copy whole 16-bit samples.
    const jsize available = std::min<jsize>(length, env->GetArrayLength(data));
    const jsize evenLength = available & ~static_cast<jsize>(1);
    if (evenLength <= 0) return;
    std::vector<int16_t> pcm(static_cast<size_t>(evenLength / 2));
    env->GetByteArrayRegion(data, 0, evenLength,
                            reinterpret_cast<jbyte*>(pcm.data()));
    player->loadPcm(std::move(pcm));
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativePlay(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    if (player) player->play();
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeGetLastStartFailure(
    JNIEnv* env, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    const std::string reason = player ? player->lastStartFailure() : std::string();
    if (reason.empty()) return nullptr;
    return env->NewStringUTF(reason.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativePause(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    if (player) player->pause();
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeStop(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    if (player) player->stop();
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeSeek(
    JNIEnv*, jobject, jlong handle, jdouble timeSeconds) {
    auto* player = toPlayer(handle);
    if (player) player->seekSeconds(timeSeconds);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeScheduleJump(
    JNIEnv*, jobject, jlong handle, jdouble targetTime, jdouble audioStart) {
    auto* player = toPlayer(handle);
    return player && player->scheduleJump(targetTime, audioStart);
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeCancelScheduledJump(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    if (player) player->cancelScheduledJump();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeSetAnchorJump(
    JNIEnv*, jobject, jlong handle, jdouble targetTime, jdouble audioStart) {
    auto* player = toPlayer(handle);
    return player && player->setAnchorJump(targetTime, audioStart);
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeClearAnchorJump(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    if (player) player->clearAnchorJump();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeConsumeJumpEvent(
    JNIEnv* env, jobject, jlong handle, jdoubleArray event) {
    auto* player = toPlayer(handle);
    if (!player || !event || env->GetArrayLength(event) < 2) {
        return false;
    }
    double sourceStartTime = 0.0;
    double targetTime = 0.0;
    if (!player->consumeJumpEvent(&sourceStartTime, &targetTime)) {
        return false;
    }
    const jdouble values[2] = {sourceStartTime, targetTime};
    env->SetDoubleArrayRegion(event, 0, 2, values);
    return true;
}

extern "C" JNIEXPORT jdouble JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeGetCurrentTime(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    return player ? player->getCurrentTimeSeconds() : 0.0;
}

extern "C" JNIEXPORT jdouble JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeGetAudioTime(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    return player ? player->getAudioTimeSeconds() : 0.0;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeIsPlaying(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    return player && player->isPlaying();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeHasAudio(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    return player && player->hasAudio();
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeSetGain(
    JNIEnv*, jobject, jlong handle, jfloat gain) {
    auto* player = toPlayer(handle);
    if (player) player->setGain(gain);
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeSetDucking(
    JNIEnv*, jobject, jlong handle, jboolean active) {
    auto* player = toPlayer(handle);
    if (player) player->setDucking(active == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeSetSpectrumTapEnabled(
    JNIEnv*, jobject, jlong handle, jboolean enabled) {
    auto* player = toPlayer(handle);
    if (player) player->setSpectrumTapEnabled(enabled == JNI_TRUE);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeReadSpectrumTap(
    JNIEnv* env, jobject, jlong handle, jfloatArray out) {
    auto* player = toPlayer(handle);
    if (!player || !out) return JNI_FALSE;
    const jsize length = env->GetArrayLength(out);
    auto* data = static_cast<jfloat*>(env->GetPrimitiveArrayCritical(out, nullptr));
    if (!data) return JNI_FALSE;
    const bool read = player->readSpectrumTap(data, static_cast<int32_t>(length));
    env->ReleasePrimitiveArrayCritical(out, data, read ? 0 : JNI_ABORT);
    return read ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeSetJukeboxAudioMode(
    JNIEnv*, jobject, jlong handle, jint mode, jint intensity) {
    auto* player = toPlayer(handle);
    if (player) player->setJukeboxAudioMode(mode, intensity);
}

extern "C" JNIEXPORT jdouble JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeGetPlaybackRate(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    return player ? player->getPlaybackRate() : 1.0;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeCloneAudioFrom(
    JNIEnv*, jobject, jlong handle, jlong sourceHandle) {
    auto* player = toPlayer(handle);
    auto* source = toPlayer(sourceHandle);
    if (!player || !source) return JNI_FALSE;
    player->cloneAudioFrom(*source);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeGetFrameCount(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    return player ? static_cast<jint>(player->getTotalFrames()) : 0;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeHasSwingBuffer(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    return player && player->hasSwingBuffer();
}

// `segments` is a flat array of {inputStartFrame, inputFrameCount,
// outputStartFrame, outputFrameCount} per half-beat. Returns a job handle that
// must be passed to nativeFinishSwingRender exactly once, or 0 when the player
// has no audio.
extern "C" JNIEXPORT jlong JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeBeginSwingRender(
    JNIEnv* env, jobject, jlong handle, jintArray segments) {
    auto* player = toPlayer(handle);
    if (!player || !segments || !player->hasAudio()) return 0;
    const jsize length = env->GetArrayLength(segments);
    if (length % kSwingSegmentFieldCount != 0) return 0;
    std::vector<jint> fields(static_cast<size_t>(length));
    env->GetIntArrayRegion(segments, 0, length, fields.data());

    auto* job = new SwingRenderJob();
    job->source = player->audioSnapshot();
    job->sampleRate = player->getSampleRate();
    job->channelCount = player->getChannelCount();
    job->segments.reserve(fields.size() / kSwingSegmentFieldCount);
    for (size_t index = 0; index + kSwingSegmentFieldCount <= fields.size();
         index += kSwingSegmentFieldCount) {
        job->segments.push_back(
            {fields[index], fields[index + 1], fields[index + 2], fields[index + 3]});
    }
    return reinterpret_cast<jlong>(job);
}

// Runs the render on the calling thread without touching the player.
// `listener.onSwingProgress(completed, total)` returning false cancels it.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeRunSwingRender(
    JNIEnv* env, jobject, jlong jobHandle, jobject listener) {
    auto* job = toSwingJob(jobHandle);
    if (!job || !listener) return JNI_FALSE;
    jclass listenerClass = env->GetObjectClass(listener);
    const jmethodID onProgress =
        env->GetMethodID(listenerClass, "onSwingProgress", "(II)Z");
    if (!onProgress) return JNI_FALSE;
    const fj::SwingProgress progress = [&](size_t completed, size_t total) {
        const jboolean keepGoing = env->CallBooleanMethod(
            listener, onProgress, static_cast<jint>(completed), static_cast<jint>(total));
        return !env->ExceptionCheck() && keepGoing == JNI_TRUE;
    };
    const auto startedAt = std::chrono::steady_clock::now();
    try {
        job->rendered = fj::renderSwingPcm(
            *job->source, job->sampleRate, job->channelCount, job->segments, progress,
            &job->output);
        const auto elapsedMs = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - startedAt).count();
        __android_log_print(
            ANDROID_LOG_INFO, kLogTag, "Swing render %s: %zu half-beats in %lld ms",
            job->rendered ? "finished" : "stopped", job->segments.size(),
            static_cast<long long>(elapsedMs));
    } catch (const std::exception& error) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Swing render failed: %s", error.what());
        job->rendered = false;
    } catch (...) {
        // Nothing may unwind across the JNI boundary.
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Swing render failed");
        job->rendered = false;
    }
    return job->rendered ? JNI_TRUE : JNI_FALSE;
}

// Frees the job. With a live player `handle` and a completed render, installs
// the swung copy; returns whether it was installed.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeFinishSwingRender(
    JNIEnv*, jobject, jlong handle, jlong jobHandle) {
    std::unique_ptr<SwingRenderJob> job(toSwingJob(jobHandle));
    auto* player = toPlayer(handle);
    if (!job || !player || !job->rendered) return JNI_FALSE;
    return player->installSwingBuffer(job->source, std::move(job->output)) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeComputePeaks(
    JNIEnv* env, jobject, jlong handle, jint bins) {
    auto* player = toPlayer(handle);
    if (!player || bins <= 0) return nullptr;
    const std::vector<float> peaks = player->computePeaks(static_cast<size_t>(bins));
    jfloatArray result = env->NewFloatArray(static_cast<jsize>(peaks.size()));
    if (!result) return nullptr;
    env->SetFloatArrayRegion(result, 0, static_cast<jsize>(peaks.size()), peaks.data());
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeSetLoopRegion(
    JNIEnv*, jobject, jlong handle, jdouble startSeconds, jdouble endSeconds, jboolean enabled) {
    auto* player = toPlayer(handle);
    if (player) player->setLoopRegion(startSeconds, endSeconds, enabled == JNI_TRUE);
}

// Snapshots the player's audio and the flattened arrangement: per part its
// slice count, slice group, mix and sample count; `partSamples` holds every
// part's sample indices in order and `slices` holds {startFrame, stopFrame,
// targetFrames} per slice in part order. Returns a job handle that must reach
// nativeFinishWubRender exactly once, or 0 when the input is malformed or the
// player has no audio.
extern "C" JNIEXPORT jlong JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeBeginWubRender(
    JNIEnv* env, jobject, jlong handle, jint partFrames, jint sampleCount,
    jintArray partSliceCounts, jintArray partSliceGroups, jfloatArray partMix,
    jintArray partSampleCounts, jintArray partSamples, jintArray slices) {
    auto* player = toPlayer(handle);
    if (!player || !player->hasAudio() || partFrames < 0 || sampleCount < 0) return 0;
    const std::vector<jint> sliceCounts = readIntArray(env, partSliceCounts);
    const std::vector<jint> sliceGroups = readIntArray(env, partSliceGroups);
    const std::vector<jfloat> mixes = readFloatArray(env, partMix);
    const std::vector<jint> sampleCounts = readIntArray(env, partSampleCounts);
    const std::vector<jint> sampleIndices = readIntArray(env, partSamples);
    const std::vector<jint> sliceFields = readIntArray(env, slices);
    const size_t partCount = sliceCounts.size();
    if (sliceGroups.size() != partCount || mixes.size() != partCount ||
        sampleCounts.size() != partCount ||
        sliceFields.size() % static_cast<size_t>(kWubSliceFieldCount) != 0) {
        return 0;
    }
    auto job = std::make_unique<WubRenderJob>();
    job->source = player->audioSnapshot();
    job->sampleRate = player->getSampleRate();
    job->channelCount = player->getChannelCount();
    job->request.partFrames = partFrames;
    job->samples.resize(static_cast<size_t>(sampleCount));
    size_t sampleOffset = 0;
    size_t sliceOffset = 0;
    for (size_t index = 0; index < partCount; index += 1) {
        fj::WubPart part;
        part.sliceGroup = sliceGroups[index];
        part.mix = mixes[index];
        const size_t partSampleCount = static_cast<size_t>(std::max<jint>(0, sampleCounts[index]));
        const size_t partSliceCount = static_cast<size_t>(std::max<jint>(0, sliceCounts[index]));
        if (sampleOffset + partSampleCount > sampleIndices.size() ||
            (sliceOffset + partSliceCount) * kWubSliceFieldCount > sliceFields.size()) {
            return 0;
        }
        for (size_t s = 0; s < partSampleCount; s += 1) {
            const jint sampleIndex = sampleIndices[sampleOffset + s];
            if (sampleIndex < 0 || sampleIndex >= sampleCount) return 0;
            part.samples.push_back(sampleIndex);
        }
        sampleOffset += partSampleCount;
        for (size_t s = 0; s < partSliceCount; s += 1) {
            const size_t base = (sliceOffset + s) * static_cast<size_t>(kWubSliceFieldCount);
            part.slices.push_back({sliceFields[base], sliceFields[base + 1], sliceFields[base + 2]});
        }
        sliceOffset += partSliceCount;
        job->request.parts.push_back(std::move(part));
    }
    return reinterpret_cast<jlong>(job.release());
}

// Hands the job one decoded sample: interleaved 16-bit PCM at its own rate.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeAddWubSample(
    JNIEnv* env, jobject, jlong jobHandle, jint index, jbyteArray data, jint length,
    jint sampleRate, jint channelCount) {
    auto* job = toWubJob(jobHandle);
    if (!job || !data || index < 0 || static_cast<size_t>(index) >= job->samples.size() ||
        sampleRate <= 0 || channelCount <= 0) {
        return JNI_FALSE;
    }
    const jsize available = std::min<jsize>(length, env->GetArrayLength(data));
    const jsize evenLength = available & ~static_cast<jsize>(1);
    if (evenLength <= 0) return JNI_FALSE;
    fj::WubSample& sample = job->samples[static_cast<size_t>(index)];
    sample.pcm.resize(static_cast<size_t>(evenLength / 2));
    env->GetByteArrayRegion(data, 0, evenLength, reinterpret_cast<jbyte*>(sample.pcm.data()));
    sample.sampleRate = sampleRate;
    sample.channelCount = channelCount;
    return JNI_TRUE;
}

// Runs the render on the calling thread without touching any player.
// `listener.onWubProgress(completed, total)` returning false cancels it.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeRunWubRender(
    JNIEnv* env, jobject, jlong jobHandle, jobject listener) {
    auto* job = toWubJob(jobHandle);
    if (!job || !listener) return JNI_FALSE;
    jclass listenerClass = env->GetObjectClass(listener);
    const jmethodID onProgress = env->GetMethodID(listenerClass, "onWubProgress", "(II)Z");
    if (!onProgress) return JNI_FALSE;
    const fj::WubProgress progress = [&](size_t completed, size_t total) {
        const jboolean keepGoing = env->CallBooleanMethod(
            listener, onProgress, static_cast<jint>(completed), static_cast<jint>(total));
        return !env->ExceptionCheck() && keepGoing == JNI_TRUE;
    };
    const auto startedAt = std::chrono::steady_clock::now();
    try {
        job->rendered = fj::renderWubPcm(
            *job->source, job->sampleRate, job->channelCount, job->request, job->samples,
            progress, &job->output);
        const auto elapsedMs = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - startedAt).count();
        __android_log_print(
            ANDROID_LOG_INFO, kLogTag, "Wub Machine render %s: %zu parts in %lld ms",
            job->rendered ? "finished" : "stopped", job->request.parts.size(),
            static_cast<long long>(elapsedMs));
    } catch (const std::exception& error) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Wub Machine render failed: %s", error.what());
        job->rendered = false;
    } catch (...) {
        // Nothing may unwind across the JNI boundary.
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Wub Machine render failed");
        job->rendered = false;
    }
    if (!job->rendered) {
        job->output.clear();
        job->output.shrink_to_fit();
    }
    job->samples.clear();
    job->samples.shrink_to_fit();
    return job->rendered ? JNI_TRUE : JNI_FALSE;
}

// Frees the job. With a live stereo player `handle` at the job's sample rate
// and a completed render, loads the remix into it; returns whether it did.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeFinishWubRender(
    JNIEnv*, jobject, jlong handle, jlong jobHandle) {
    std::unique_ptr<WubRenderJob> job(toWubJob(jobHandle));
    auto* player = toPlayer(handle);
    if (!job || !player || !job->rendered || job->output.empty()) return JNI_FALSE;
    if (player->getChannelCount() != 2 || player->getSampleRate() != job->sampleRate) {
        return JNI_FALSE;
    }
    player->loadPcm(std::move(job->output));
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeLoadCowbellSample(
    JNIEnv* env,
    jobject,
    jlong handle,
    jint sampleIndex,
    jbyteArray data,
    jint sampleRate,
    jint channelCount) {
    auto* player = toPlayer(handle);
    if (!player || !data) return;
    jsize length = env->GetArrayLength(data);
    if (length <= 0) return;
    std::vector<int16_t> pcm(static_cast<size_t>(length / 2));
    env->GetByteArrayRegion(data, 0, length, reinterpret_cast<jbyte*>(pcm.data()));
    player->loadCowbellSample(sampleIndex, std::move(pcm), sampleRate, channelCount);
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeScheduleCowbellHit(
    JNIEnv*,
    jobject,
    jlong handle,
    jint sampleIndex,
    jdouble targetTimeSeconds,
    jfloat leftVolume,
    jfloat rightVolume) {
    auto* player = toPlayer(handle);
    if (player) {
        player->scheduleCowbellHit(sampleIndex, targetTimeSeconds, leftVolume, rightVolume);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeCancelCowbellHits(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    if (player) player->cancelCowbellHits();
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeCancelPendingCowbellHits(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    if (player) player->cancelPendingCowbellHits();
}

extern "C" JNIEXPORT void JNICALL
Java_com_foreverjukebox_app_audio_BufferedAudioPlayer_nativeRelease(
    JNIEnv*, jobject, jlong handle) {
    auto* player = toPlayer(handle);
    if (!player) return;
    player->close();
    delete player;
}
