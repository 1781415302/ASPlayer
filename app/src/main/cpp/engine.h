#pragma once

#include <array>
#include <complex>
#include <cstdint>
#include <vector>

struct Settings {
    int mode = 2;  // 0 bypass, 1 gentle, 2 comfort, 3 sleep
    int noiseDb = 6;
    int hum = 0;
    int highPass = 20;
    int sample = 0;
    int ceilingDb = -9;
};

class Engine {
public:
    Engine(int sampleRate, int channels);
    // Buffers contain interleaved signed PCM. Reserve frames + 2 * hop output frames.
    int process(const int16_t* input, int frames, int16_t* output, Settings settings);
    int drain(int16_t* output);
    int sampleProgress() const { return progress; }

private:
    using Complex = std::complex<float>;
    using Buffer = std::vector<float>;
    struct Filter {
        double b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0;
        std::vector<double> x1, x2, y1, y2;
        void configure(int rate, int channels, int hz, bool notch);
        float run(float x, int c);
    };
    const int rate, channels, hop, n;
    std::array<Filter, 5> filters;
    std::vector<Complex> roots, bins;
    std::vector<int> reversed;
    Buffer window, previous, incoming, overlap, block, pending;
    Buffer power, smooth, minimum, floorPower, mask, captured;
    int filled = 0, previousFrames = 0, pendingFrames = 0;
    int statsAge = 0, samples = 0, progress = 0;
    int64_t elapsed = 0;
    float gainDb = 0, limiter = 1, pendingGain = 0, leftGain = 0, blend = 0;
    struct Tone {
        double coeff = 0, a = 0, b = 0;
        void add(double x) {
            double v = x + coeff*a - b;
            b = a;
            a = v;
        }
        double power() const { return a*a + b*b - coeff*a*b; }
    };
    std::array<Tone, 6> tones;
    int toneFrames = 0, candidate = 0, humHz = 0;
    void detectHum(float sample);
    void setHum(int hz);
    Settings options;
    void fft(Complex* data, bool inverse);
    void spectrum();
    void updateMask();
    void configure(Settings next);
    int step(int frames, int16_t* output);
    int emit(int16_t* output, float nextGain);
    float level(int frames);
};
