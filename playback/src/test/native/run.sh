#!/bin/sh
# Host-side test of the native sequencer (wait gate, count-in, negative seek, end of song)
# using a stub Oboe. Usage: playback/src/test/native/run.sh path/to/GeneralUser-GS.sf2
set -e
D=$(cd "$(dirname "$0")" && pwd)
SRC="$D/../../main/cpp"
g++ -std=c++17 -O1 -I"$D/stub" -I"$SRC" -I"$SRC/third_party" "$D/test.cpp" "$SRC/synth_engine.cpp" "$SRC/tsf_impl.cpp" -o /tmp/synth_host_test -lpthread
/tmp/synth_host_test "${1:-$D/../../../../app/src/main/assets/soundfonts/GeneralUser-GS.sf2}"
