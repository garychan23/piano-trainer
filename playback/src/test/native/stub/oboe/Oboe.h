#pragma once
#include <memory>
#include <cstdint>
namespace oboe {
enum class Result { OK, ErrorDisconnected };
inline const char* convertToText(Result) { return "r"; }
enum class DataCallbackResult { Continue, Stop };
enum class Direction { Output };
enum class PerformanceMode { LowLatency };
enum class SharingMode { Exclusive };
enum class AudioFormat { Float };
enum ChannelCount { Stereo = 2 };
enum class Usage { Game };
enum class ContentType { Music };
template <typename T> struct ResultWithValue { T v; bool ok; explicit operator bool() const { return ok; } T value() const { return v; } };
class AudioStream;
class AudioStreamDataCallback { public: virtual ~AudioStreamDataCallback() = default; virtual DataCallbackResult onAudioReady(AudioStream*, void*, int32_t) = 0; };
class AudioStreamErrorCallback { public: virtual ~AudioStreamErrorCallback() = default; virtual void onErrorAfterClose(AudioStream*, Result) {} };
class AudioStream {
public:
  Result stop() { return Result::OK; } Result close() { return Result::OK; }
  int32_t getSampleRate() { return 48000; } int32_t getFramesPerBurst() { return 192; }
  void setBufferSizeInFrames(int32_t) {} Result requestStart() { return Result::OK; }
  ResultWithValue<double> calculateLatencyMillis() { return {30.0, true}; }
};
class AudioStreamBuilder {
public:
  AudioStreamBuilder* setDirection(Direction) { return this; } AudioStreamBuilder* setPerformanceMode(PerformanceMode) { return this; }
  AudioStreamBuilder* setSharingMode(SharingMode) { return this; } AudioStreamBuilder* setFormat(AudioFormat) { return this; }
  AudioStreamBuilder* setChannelCount(ChannelCount) { return this; } AudioStreamBuilder* setUsage(Usage) { return this; }
  AudioStreamBuilder* setContentType(ContentType) { return this; } AudioStreamBuilder* setDataCallback(AudioStreamDataCallback*) { return this; }
  AudioStreamBuilder* setDeviceId(int32_t id) { device = id; return this; }
  static inline int32_t device = 0;
  static inline int opened = 0;
  AudioStreamBuilder* setErrorCallback(AudioStreamErrorCallback*) { return this; }
  Result openStream(std::shared_ptr<AudioStream>& s) { opened++; if (device == 99) return Result::ErrorDisconnected; s = std::make_shared<AudioStream>(); return Result::OK; }
};
}
