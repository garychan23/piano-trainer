#pragma once

#include <oboe/Oboe.h>
#include <atomic>
#include <cstdint>
#include <mutex>
#include <string>
#include <vector>

struct tsf;

namespace piano {

enum EventType : uint8_t { NOTE_ON = 0, NOTE_OFF = 1, CLICK = 2 };
enum HandId : uint8_t { HAND_RIGHT = 0, HAND_LEFT = 1, HAND_NONE = 2 };

struct Event {
    double timeMs;   // song time at 100% speed
    uint8_t type;
    uint8_t key;
    uint8_t velocity;
    uint8_t hand;
};

/** Live (unscheduled) command from the UI thread, e.g. tapping a key. */
struct LiveCommand {
    uint8_t kind;    // 0 = on, 1 = off, 2 = all off
    uint8_t channel;
    uint8_t key;
    uint8_t velocity;
};

/** Lock-free single-producer/single-consumer queue for LiveCommands. */
class CommandQueue {
public:
    bool push(const LiveCommand& c) {
        const auto w = write_.load(std::memory_order_relaxed);
        const auto next = (w + 1) % kSize;
        if (next == read_.load(std::memory_order_acquire)) return false;
        buf_[w] = c;
        write_.store(next, std::memory_order_release);
        return true;
    }
    bool pop(LiveCommand& out) {
        const auto r = read_.load(std::memory_order_relaxed);
        if (r == write_.load(std::memory_order_acquire)) return false;
        out = buf_[r];
        read_.store((r + 1) % kSize, std::memory_order_release);
        return true;
    }
private:
    static constexpr size_t kSize = 256;
    LiveCommand buf_[kSize]{};
    std::atomic<size_t> write_{0};
    std::atomic<size_t> read_{0};
};

/**
 * SoundFont synth + sample-accurate sequencer running inside the Oboe audio callback.
 * The song clock lives here, so what you hear and the reported position never drift.
 */
class SynthEngine : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
    ~SynthEngine() override;

    bool loadSoundFont(const std::string& path);
    bool start();
    void stop();
    /** Plays through the audio device with this Android id, or wherever Android sends sound when 0. */
    void setOutputDevice(int32_t id);

    void setEvents(std::vector<Event>&& events, double songLengthMs);
    void play();
    void pause();
    void seek(double ms);
    void setSpeed(float speed) { speed_.store(speed); }
    void setMuteMask(int mask) { muteMask_.store(mask); }   // bit 0 = right, bit 1 = left
    void setMetronome(bool on) { metronome_.store(on); }
    void setLoop(double startMs, double endMs) { loopStart_.store(startMs); loopEnd_.store(endMs); }
    void setVolume(float v) { volume_.store(v); }
    /** Wait mode: the song clock won't pass this point until it is moved (use a huge value to disable). */
    void setWaitGate(double ms) { waitGate_.store(ms); }
    /** When true, song notes are not rendered (the piano plays them over MIDI); clicks still are. */
    void setSongMuted(bool m) { songMuted_.store(m); }
    /**
     * Count-in clicks to play before [startMs]. Song events earlier than startMs are skipped while
     * the count-in is active, so starting mid-song doesn't replay the bar before it.
     */
    void setCountIn(std::vector<double>&& clickTimes, std::vector<uint8_t>&& accents, double startMs);

    void liveNoteOn(int channel, int key, int velocity);
    void liveNoteOff(int channel, int key);

    double positionMs() const { return positionMs_.load(); }
    /**
     * Consistent snapshot of the song clock: song position at the start of the most recent
     * audio buffer, the CLOCK_MONOTONIC time (ns, same base as System.nanoTime) that buffer was
     * rendered, the speed, and whether it is playing.
     */
    void clock(double out[4]) const;
    bool isPlaying() const { return playing_.load(); }
    /** Output latency (ms) reported by the audio HAL, or -1 if unknown. */
    double outputLatencyMs();

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* stream, void* audioData, int32_t numFrames) override;
    void onErrorAfterClose(oboe::AudioStream* stream, oboe::Result error) override;

private:
    void dispatch(const Event& e);
    void allNotesOff();
    bool openStream();
    void closeStream();
    void startStream();

    tsf* synth_ = nullptr;
    /** Guards stream_: the device can be changed while a lost stream is being reopened. */
    std::mutex streamMutex_;
    std::shared_ptr<oboe::AudioStream> stream_;
    int32_t deviceId_ = 0;
    int sampleRate_ = 48000;

    std::mutex eventsMutex_;
    std::vector<Event> events_;
    size_t cursor_ = 0;
    double songLengthMs_ = 0.0;

    std::atomic<double> positionMs_{0.0};
    std::atomic<double> pendingSeek_{kNoSeek};
    static constexpr double kNoSeek = -1.0e12;
    std::atomic<uint32_t> clockSeq_{0};
    std::atomic<double> clockPos_{0.0};
    std::atomic<int64_t> clockNanos_{0};
    std::atomic<bool> playing_{false};
    std::atomic<float> speed_{1.0f};
    std::atomic<int> muteMask_{0};
    std::atomic<bool> metronome_{false};
    std::atomic<double> loopStart_{0.0};
    std::atomic<double> loopEnd_{-1.0};
    std::atomic<float> volume_{1.0f};
    CommandQueue live_;
    std::atomic<double> waitGate_{1.0e18};
    std::atomic<bool> songMuted_{false};
    std::vector<double> countIn_;
    std::vector<uint8_t> countInAccent_;
    size_t countInCursor_ = 0;
    double silenceUntil_ = -1.0e18;
};

}  // namespace piano
