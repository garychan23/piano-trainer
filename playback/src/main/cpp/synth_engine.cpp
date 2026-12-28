#include "synth_engine.h"
#include "tsf.h"

#include <android/log.h>
#include <algorithm>
#include <cstring>
#include <ctime>

#define LOG_TAG "PianoSynth"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace piano {

namespace {
constexpr int kChannelRight = 0;
constexpr int kChannelLeft = 1;
constexpr int kChannelDrums = 9;
constexpr int kChunkFrames = 64;        // ~1.3 ms scheduling resolution at 48 kHz
constexpr double kTailMs = 1500.0;      // let the last notes ring before stopping
}

SynthEngine::~SynthEngine() {
    stop();
    if (synth_) tsf_close(synth_);
}

bool SynthEngine::loadSoundFont(const std::string& path) {
    tsf* f = tsf_load_filename(path.c_str());
    if (!f) {
        LOGE("Failed to load SoundFont %s", path.c_str());
        return false;
    }
    if (synth_) tsf_close(synth_);
    synth_ = f;
    return true;
}

bool SynthEngine::openStream() {
    oboe::AudioStreamBuilder b;
    b.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(oboe::ChannelCount::Stereo)
        ->setUsage(oboe::Usage::Game)
        ->setContentType(oboe::ContentType::Music)
        ->setDataCallback(this)
        ->setErrorCallback(this);
    if (deviceId_ != 0) b.setDeviceId(deviceId_);
    oboe::Result r = b.openStream(stream_);
    if (r != oboe::Result::OK && deviceId_ != 0) {
        LOGE("Device %d refused (%s), using the default", deviceId_, oboe::convertToText(r));
        b.setDeviceId(0);   // oboe::kUnspecified
        r = b.openStream(stream_);
    }
    if (r != oboe::Result::OK) {
        LOGE("openStream failed: %s", oboe::convertToText(r));
        return false;
    }
    sampleRate_ = stream_->getSampleRate();
    stream_->setBufferSizeInFrames(stream_->getFramesPerBurst() * 2);
    return true;
}

bool SynthEngine::start() {
    if (!synth_) return false;
    std::lock_guard<std::mutex> lock(streamMutex_);
    if (!openStream()) return false;
    tsf_set_output(synth_, TSF_STEREO_INTERLEAVED, sampleRate_, -6.0f);
    tsf_set_max_voices(synth_, 128);   // pre-allocate so the audio thread never mallocs voices
    tsf_channel_set_presetnumber(synth_, kChannelRight, 0, 0);   // Acoustic Grand Piano
    tsf_channel_set_presetnumber(synth_, kChannelLeft, 0, 0);
    tsf_channel_set_presetnumber(synth_, 2, 0, 0);               // preview / on-screen keyboard
    tsf_channel_set_presetnumber(synth_, kChannelDrums, 0, 1);   // GM drum kit for the metronome
    tsf_channel_set_volume(synth_, kChannelDrums, 0.8f);
    oboe::Result r = stream_->requestStart();
    if (r != oboe::Result::OK) {
        LOGE("requestStart failed: %s", oboe::convertToText(r));
        return false;
    }
    LOGI("Audio started: %d Hz, burst %d", sampleRate_, stream_->getFramesPerBurst());
    return true;
}

void SynthEngine::stop() {
    std::lock_guard<std::mutex> lock(streamMutex_);
    closeStream();
}

void SynthEngine::closeStream() {
    if (!stream_) return;
    stream_->stop();
    stream_->close();
    stream_.reset();
}

/** Starts a newly opened stream, which may run at another sample rate than the last one. */
void SynthEngine::startStream() {
    tsf_set_output(synth_, TSF_STEREO_INTERLEAVED, sampleRate_, -6.0f);
    stream_->requestStart();
}

void SynthEngine::setOutputDevice(int32_t id) {
    std::lock_guard<std::mutex> lock(streamMutex_);
    if (id == deviceId_) return;
    deviceId_ = id;
    closeStream();
    if (openStream()) startStream();
}

void SynthEngine::onErrorAfterClose(oboe::AudioStream* closed, oboe::Result error) {
    // Headphones unplugged, Bluetooth route change, etc.: reopen on the new device.
    LOGI("Stream closed (%s), reopening", oboe::convertToText(error));
    std::lock_guard<std::mutex> lock(streamMutex_);
    if (stream_.get() != closed) return;   // already replaced by setOutputDevice
    stream_.reset();
    if (openStream()) startStream();
}

void SynthEngine::setEvents(std::vector<Event>&& events, double songLengthMs) {
    std::lock_guard<std::mutex> lock(eventsMutex_);
    events_ = std::move(events);
    countIn_.clear();
    countInAccent_.clear();
    silenceUntil_ = -1.0e18;
    waitGate_.store(1.0e18);
    songLengthMs_ = songLengthMs;
    cursor_ = 0;
    playing_.store(false);
    positionMs_.store(0.0);
    pendingSeek_.store(0.0);
}

void SynthEngine::setCountIn(std::vector<double>&& clickTimes, std::vector<uint8_t>&& accents, double startMs) {
    std::lock_guard<std::mutex> lock(eventsMutex_);
    countIn_ = std::move(clickTimes);
    countInAccent_ = std::move(accents);
    countInCursor_ = 0;
    silenceUntil_ = startMs;
}

void SynthEngine::play() {
    if (positionMs_.load() >= songLengthMs_ + kTailMs - 1.0) pendingSeek_.store(0.0);
    playing_.store(true);
}

void SynthEngine::pause() {
    playing_.store(false);
    live_.push({2, 0, 0, 0});
}

// Negative positions are allowed: they give a lead-in before the first note.
void SynthEngine::seek(double ms) { pendingSeek_.store(std::max(-10000.0, ms)); }

void SynthEngine::clock(double out[4]) const {
    uint32_t s1, s2;
    double pos;
    int64_t nanos;
    do {
        s1 = clockSeq_.load(std::memory_order_acquire);
        pos = clockPos_.load(std::memory_order_relaxed);
        nanos = clockNanos_.load(std::memory_order_relaxed);
        s2 = clockSeq_.load(std::memory_order_acquire);
    } while (s1 != s2 || (s1 & 1u));
    out[0] = pos;
    out[1] = (double) nanos;
    out[2] = speed_.load();
    out[3] = playing_.load() ? 1.0 : 0.0;
}

void SynthEngine::liveNoteOn(int channel, int key, int velocity) {
    live_.push({0, (uint8_t) channel, (uint8_t) key, (uint8_t) velocity});
}

void SynthEngine::liveNoteOff(int channel, int key) {
    live_.push({1, (uint8_t) channel, (uint8_t) key, 0});
}

double SynthEngine::outputLatencyMs() {
    std::lock_guard<std::mutex> lock(streamMutex_);
    if (!stream_) return -1.0;
    auto result = stream_->calculateLatencyMillis();
    return result ? result.value() : -1.0;
}

void SynthEngine::allNotesOff() {
    tsf_channel_note_off_all(synth_, kChannelRight);
    tsf_channel_note_off_all(synth_, kChannelLeft);
}

void SynthEngine::dispatch(const Event& e) {
    switch (e.type) {
        case NOTE_ON: {
            if (songMuted_.load(std::memory_order_relaxed)) return;
            const int mask = muteMask_.load(std::memory_order_relaxed);
            if (e.hand == HAND_RIGHT && (mask & 1)) return;
            if (e.hand == HAND_LEFT && (mask & 2)) return;
            tsf_channel_note_on(synth_, e.hand == HAND_LEFT ? kChannelLeft : kChannelRight, e.key, e.velocity / 127.0f);
            break;
        }
        case NOTE_OFF:
            tsf_channel_note_off(synth_, e.hand == HAND_LEFT ? kChannelLeft : kChannelRight, e.key);
            break;
        case CLICK:
            if (metronome_.load(std::memory_order_relaxed)) {
                tsf_channel_note_on(synth_, kChannelDrums, e.key, e.velocity / 127.0f);
                tsf_channel_note_off(synth_, kChannelDrums, e.key);
            }
            break;
    }
}

oboe::DataCallbackResult SynthEngine::onAudioReady(oboe::AudioStream*, void* audioData, int32_t numFrames) {
    auto* out = static_cast<float*>(audioData);
    std::unique_lock<std::mutex> lock(eventsMutex_, std::try_to_lock);
    if (!lock.owns_lock() || !synth_) {
        std::memset(out, 0, sizeof(float) * numFrames * 2);
        return oboe::DataCallbackResult::Continue;
    }

    LiveCommand c{};
    while (live_.pop(c)) {
        if (c.kind == 0) tsf_channel_note_on(synth_, c.channel, c.key, c.velocity / 127.0f);
        else if (c.kind == 1) tsf_channel_note_off(synth_, c.channel, c.key);
        else allNotesOff();
    }

    auto doSeek = [this](double ms) {
        allNotesOff();
        cursor_ = std::lower_bound(events_.begin(), events_.end(), ms,
                                   [](const Event& e, double t) { return e.timeMs < t; }) - events_.begin();
        // A count-in only applies to the seek that set it up (to just before its start).
        if (ms >= silenceUntil_) { countIn_.clear(); countInAccent_.clear(); silenceUntil_ = -1.0e18; }
        countInCursor_ = std::lower_bound(countIn_.begin(), countIn_.end(), ms) - countIn_.begin();
        positionMs_.store(ms, std::memory_order_relaxed);
    };

    const double seekTo = pendingSeek_.exchange(kNoSeek);
    if (seekTo > kNoSeek) doSeek(seekTo);

    double pos = positionMs_.load(std::memory_order_relaxed);
    {
        timespec ts{};
        clock_gettime(CLOCK_MONOTONIC, &ts);
        clockSeq_.fetch_add(1, std::memory_order_acq_rel);
        clockPos_.store(pos, std::memory_order_relaxed);
        clockNanos_.store((int64_t) ts.tv_sec * 1000000000LL + ts.tv_nsec, std::memory_order_relaxed);
        clockSeq_.fetch_add(1, std::memory_order_acq_rel);
    }
    const double msPerFrame = 1000.0 / sampleRate_;

    for (int offset = 0; offset < numFrames; offset += kChunkFrames) {
        const int n = std::min(kChunkFrames, numFrames - offset);
        if (playing_.load(std::memory_order_relaxed)) {
            const double gate = waitGate_.load(std::memory_order_relaxed);
            double end = pos + n * msPerFrame * speed_.load(std::memory_order_relaxed);
            if (end > gate) end = std::max(pos, gate);   // wait mode: hold here until the notes are played
            while (countInCursor_ < countIn_.size() && countIn_[countInCursor_] < end) {
                const int key = countInAccent_[countInCursor_] ? 76 : 77;
                tsf_channel_note_on(synth_, 9, key, countInAccent_[countInCursor_] ? 0.95f : 0.75f);
                tsf_channel_note_off(synth_, 9, key);
                countInCursor_++;
            }
            while (cursor_ < events_.size() && events_[cursor_].timeMs < end) {
                if (events_[cursor_].timeMs >= silenceUntil_ || events_[cursor_].type == NOTE_OFF) dispatch(events_[cursor_]);
                cursor_++;
            }
            pos = end;
            const double loopEnd = loopEnd_.load(std::memory_order_relaxed);
            if (loopEnd > 0.0 && pos >= loopEnd) {
                doSeek(loopStart_.load(std::memory_order_relaxed));
                pos = positionMs_.load(std::memory_order_relaxed);
            } else if (pos >= songLengthMs_ + kTailMs) {
                playing_.store(false);
                allNotesOff();
            }
        }
        tsf_render_float(synth_, out + offset * 2, n, 0);
    }

    const float vol = volume_.load(std::memory_order_relaxed);
    if (vol != 1.0f) for (int i = 0; i < numFrames * 2; ++i) out[i] *= vol;

    positionMs_.store(pos, std::memory_order_relaxed);
    return oboe::DataCallbackResult::Continue;
}

}  // namespace piano
