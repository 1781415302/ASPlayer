#include "engine.h"
#include <algorithm>
#include <cassert>
#include <chrono>
#include <cmath>
#include <iostream>
#include <random>

using Pcm = std::vector<int16_t>;
constexpr int rate = 48000;

Pcm run(const Pcm& in, Settings s, int channels = 1, int hz = rate) {
    Engine engine(hz, channels);
    Pcm out(in.size() + channels * 3072);
    int pos = 0;
    int length = int(in.size()) / channels;
    for (int i = 0; i < length;) {
        int count = std::min(length-i, 1+(i*97)%1657);
        pos += engine.process(in.data()+i*channels, count, out.data()+pos*channels, s);
        i += count;
    }
    pos += engine.drain(out.data()+pos*channels);
    assert(pos == length);
    if (s.sample) assert(engine.sampleProgress() == 100);
    out.resize(in.size());
    return out;
}

double db(const Pcm& in, int start, int end) {
    double sum = 0;
    for (int i = start; i < end; ++i) sum += double(in[i])*in[i];
    return 10*std::log10(sum/(end-start) + 1e-12);
}

int main() {
    std::mt19937 rng(7);
    Settings bypass{0};
    for (int hz : {16000,44100,48000,96000})
        for (int channels : {1,2,6})
            for (int n : {1,37,511,512,1023,1024,2048,3071,13049}) {
                Pcm src(n*channels);
                for (auto& x : src) x = int16_t(rng());
                assert(run(src, bypass, channels, hz) == src);
                run(src, Settings{}, channels, hz);
            }
    Settings comfort{2,0,0,0};
    Pcm src(rate * 8);
    auto tone = [](int i, int hz) { return std::sin(i*6.283185307179586*hz/rate); };
    for (int i = 0; i < int(src.size()); ++i)
        src[i] = int16_t((i < 4*rate ? 500 : 12500) * tone(i,800));
    auto out = run(src,comfort);
    auto gap = [](const Pcm& a) { return db(a,rate*7,rate*8) - db(a,rate*3,rate*4); };
    std::cout << "RMS gap: " << gap(src) << " -> " << gap(out) << " dB\n";
    assert(gap(out) < 9 && gap(out) > 0);
    std::fill(src.begin(),src.end(),0);
    src[rate] = -32768;
    src[rate*2+511] = 32767;
    out = run(src,comfort);
    assert(out[rate] != 0 && out[rate*2+511] != 0);
    for (auto x : out) assert(std::abs(int(x)) <= 11628);
    for (int hz : {50,60}) {
        for (int i = 0; i < int(src.size()); ++i) src[i] = int16_t(6000*tone(i,hz));
        out = run(src,Settings{2,0,hz,0});
        double cut = db(src,rate*4,rate*8)-db(out,rate*4,rate*8);
        std::cout << hz << " Hz attenuation: " << cut << " dB\n";
        assert(cut > 30);
        out = run(src,Settings{2,0,-1,0});
        assert(db(src,rate*4,rate*8) - db(out,rate*4,rate*8) > 30);
    }
    for (int i = 0; i < int(src.size()); ++i) src[i] = int16_t(6000*tone(i,54));
    assert(run(src, Settings{2,0,-1,0}) == run(src, comfort));
    for (auto& x : src) x = int16_t(int(rng()%241)-120);
    auto dry = run(src,comfort);
    for (int sample : {0,1}) {
        auto wet = run(src,Settings{2,12,0,0,sample});
        double cut = db(dry,rate*6,rate*8)-db(wet,rate*6,rate*8);
        std::cout << (sample ? "Sample" : "Adaptive") << " hiss reduction: " << cut << " dB\n";
        assert(cut > 2);
    }
    Pcm stereo(rate*2*20);
    for (int i=0; i<rate*20; ++i) {
        stereo[2*i+1] = int16_t(9000*tone(i,1100));
        stereo[2*i] = 2*stereo[2*i+1];
    }
    auto now = std::chrono::steady_clock::now();
    out = run(stereo,Settings{2,6,50,35},2);
    std::chrono::duration<double> time = std::chrono::steady_clock::now()-now;
    std::cout << "20s stereo DSP: " << time.count() << "s\n";
    for (int i=0;i<rate*20;++i) assert(std::abs(out[2*i]-2*out[2*i+1]) <= 2);
    std::cout << "PASS\n";
}
