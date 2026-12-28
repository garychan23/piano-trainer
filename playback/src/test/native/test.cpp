#include "synth_engine.h"
#include <cassert>
#include <cstdio>
#include <cmath>
#include <vector>
using namespace piano;
static std::vector<float> buf(256*2);
static void run(SynthEngine& e, double ms) { int frames = (int)(ms * 48); for (int i = 0; i < frames; i += 256) e.onAudioReady(nullptr, buf.data(), 256); }
static float rms() { double s=0; for (float v: buf) s+=v*v; return sqrt(s/buf.size()); }
int main(int, char** argv) {
  SynthEngine e; assert(e.loadSoundFont(argv[1])); assert(e.start());
  // notes at 0, 1000, 2000 ms (right hand), song length 3000
  std::vector<Event> ev = {{0,NOTE_ON,60,100,0},{500,NOTE_OFF,60,0,0},{1000,NOTE_ON,64,100,0},{1500,NOTE_OFF,64,0,0},{2000,NOTE_ON,67,100,0},{2500,NOTE_OFF,67,0,0}};
  e.setEvents(std::move(ev), 3000);
  run(e, 10);
  // 1) plain play advances
  e.play(); run(e, 200); printf("pos after 200ms: %.1f\n", e.positionMs()); assert(fabs(e.positionMs()-200) < 10);
  // 2) wait gate holds at 1000
  e.setWaitGate(1000); run(e, 2000); printf("gated pos: %.1f\n", e.positionMs()); assert(fabs(e.positionMs()-1000) < 0.01);
  double c[4]; e.clock(c); printf("clock pos %.1f playing %.0f\n", c[0], c[3]);
  e.setWaitGate(1e18); run(e, 100); printf("released pos: %.1f\n", e.positionMs()); assert(e.positionMs() > 1050);
  // 3) count-in from 2000: clicks at 800,1200,1600 (beat 400) with silence before 2000; seek to 780
  e.pause(); run(e, 20);
  e.setCountIn({800,1200,1600}, {1,0,0}, 2000); e.seek(780); e.play();
  run(e, 25); // first click at 800 should be sounding (drums), the song note at 1000 must NOT play
  float r1 = rms(); printf("rms around first click: %.4f\n", r1);
  run(e, 500); // pos ~1300: past the note at 1000 which is silenced
  printf("pos %.1f rms %.4f (song note at 1000 must be silent)\n", e.positionMs(), rms()); assert(rms() < 0.01);
  // 4) negative seek allowed
  e.seek(-500); run(e, 10); printf("neg pos %.1f\n", e.positionMs()); assert(e.positionMs() < 0);
  // 5) end of song stops
  e.setWaitGate(1e18); e.seek(2900); e.play(); run(e, 2000); printf("playing at end: %d pos %.1f\n", e.isPlaying(), e.positionMs()); assert(!e.isPlaying());
  // 6) changing the output device reopens once; a refused device falls back; a late error for an old stream is ignored
  int n = oboe::AudioStreamBuilder::opened;
  e.setOutputDevice(7); assert(oboe::AudioStreamBuilder::device == 7 && oboe::AudioStreamBuilder::opened == n + 1);
  e.setOutputDevice(7); assert(oboe::AudioStreamBuilder::opened == n + 1);
  e.onErrorAfterClose(nullptr, oboe::Result::ErrorDisconnected); assert(oboe::AudioStreamBuilder::opened == n + 1);
  e.setOutputDevice(99); assert(oboe::AudioStreamBuilder::device == 0); assert(e.outputLatencyMs() > 0);
  puts("ALL OK");
}
