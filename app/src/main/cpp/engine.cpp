#include "engine.h"
#include <algorithm>
#include <cmath>

namespace {
constexpr float pi = 3.14159265359f;
float dbGain(float db) { return std::pow(10.f, db * 0.05f); }
}

void Engine::Filter::configure(int rate, int channels, int hz, bool notch) {
    x1.assign(channels, 0); x2 = y1 = y2 = x1;
    if (!hz) {
        b0 = 1; b1 = b2 = a1 = a2 = 0;
        return;
    }
    double w = 2.0 * pi * hz / rate;
    double q = notch ? hz / 3.0 : 0.7071;
    double alpha = std::sin(w) / (2 * q);
    double k = 1 / (1 + alpha);
    a1 = -2 * std::cos(w) * k;
    a2 = (1 - alpha) * k;
    b0 = b2 = notch ? k : (1 + std::cos(w)) * k / 2;
    b1 = notch ? a1 : -2 * b0;
}

float Engine::Filter::run(float x, int c) {
    double y = b0*x + b1*x1[c] + b2*x2[c] - a1*y1[c] - a2*y2[c];
    x2[c] = x1[c]; x1[c] = x;
    y2[c] = y1[c]; y1[c] = y;
    return y;
}

Engine::Engine(int sampleRate, int count)
    : rate(sampleRate), channels(count),
      hop(rate <= 24000 ? 256 : rate <= 48000 ? 512 : 1024), n(hop * 2),
      roots(hop), bins(n * count), reversed(n), window(n),
      previous(hop * count), incoming(previous), overlap(previous), block(previous), pending(previous),
      power(hop+1), smooth(power), minimum(hop+1, 1e20f), floorPower(power),
      mask(hop+1, 1), captured(power) {
    for (int i = 0; i < n; ++i) {
        window[i] = std::sin(pi * (i + 0.5f) / n);
        if (i < hop) roots[i] = std::polar(1.f, -2*pi*i/n);
        reversed[i] = (reversed[i/2] >> 1) | ((i & 1) * hop);
    }
    options.highPass = -1;
    options.hum = -2;
    const int hz[] = {46,50,54,56,60,64};
    for (int i = 0; i < 6; ++i) tones[i].coeff = 2 * std::cos(2.0 * pi * hz[i] / rate);
}

void Engine::setHum(int hz) {
    if (hz == humHz) return;
    humHz = hz;
    for (int i = 1; i <= 4; ++i)
        filters[i].configure(rate, channels, hz * i, true);
}

// Compare 0.5 s Goertzel windows to neighbouring bins. Require two consistent
// windows before locking a notch, so short bass transients do not trigger it.
void Engine::detectHum(float sample) {
    for (auto& t : tones) t.add(sample);
    if (++toneFrames < rate/2) return;
    double best = 1e-9 * toneFrames * toneFrames;
    int strongest = 0;
    for (int i : {1,4}) {
        double p = tones[i].power();
        if (p > best && p > 12 * (tones[i-1].power()+tones[i+1].power())) {
            best = p;
            strongest = i == 1 ? 50 : 60;
        }
    }
    if (candidate == strongest && strongest) setHum(strongest);
    candidate = strongest;
    toneFrames = 0;
    for (auto& t : tones) t.a = t.b = 0;
}

void Engine::configure(Settings next) {
    if (!next.mode) {
        next.highPass = next.hum = next.noiseDb = next.sample = 0;
    }
    if (next.highPass != options.highPass)
        filters[0].configure(rate, channels, next.highPass, false);
    if (next.hum != options.hum) {
        setHum(std::max(0, next.hum));
        candidate = toneFrames = 0;
        for (auto& t : tones) t.a = t.b = 0;
    }
    if (next.sample != options.sample) {
        samples = progress = 0;
        std::fill(captured.begin(), captured.end(), 0);
    }
    options = next;
}

void Engine::fft(Complex* data, bool inverse) {
    for (int i = 0; i < n; ++i)
        if (reversed[i] > i) std::swap(data[i], data[reversed[i]]);
    for (int width = 2; width <= n; width *= 2) {
        int half = width / 2;
        for (int start = 0; start < n; start += width) {
            for (int k = 0; k < half; ++k) {
                Complex root = roots[k * (n/width)];
                Complex t = data[start+k+half] * (inverse ? std::conj(root) : root);
                data[start+k+half] = data[start+k] - t;
                data[start+k] += t;
            }
        }
    }
}

void Engine::updateMask() {
    bool learn = options.sample && progress < 100;
    if (learn) ++samples;
    float lower = dbGain(-options.noiseDb);
    bool rollover = ++statsAge * hop >= rate;
    for (int k = 0; k <= hop; ++k) {
        float p = power[k];
        if (learn) captured[k] += (p - captured[k]) / samples;
        smooth[k] += 0.18f * (p - smooth[k]);
        if (statsAge >= 5) minimum[k] = std::min(minimum[k], smooth[k]);
        if (rollover) {
            // Limit automatic learning to quiet material. A sustained foreground
            // sound must not immediately become the estimated noise floor.
            float cap = n * channels * 0.000032f;
            float estimate = std::min(cap, minimum[k] * 1.45f);
            floorPower[k] += (estimate < floorPower[k] ? 0.75f : 0.35f) * (estimate - floorPower[k]);
            minimum[k] = 1e20f;
        }
        float noise = progress == 100 ? captured[k] : floorPower[k];
        float local = (2*p + power[std::max(0,k-1)] + power[std::min(hop,k+1)]) / 4;
        float desired = std::max(lower, 1.f - noise / (local + 0.5f * smooth[k] + 1e-12f));
        mask[k] += (desired > mask[k] ? 0.65f : 0.12f) * (desired - mask[k]);
    }
    if (rollover) statsAge = 0;
    if (learn) progress = std::min(100, samples * hop * 100 / (3 * rate));
}

void Engine::spectrum() {
    std::fill(power.begin(), power.end(), 0);
    for (int c = 0; c < channels; ++c) {
        Complex* x = bins.data() + c*n;
        for (int i = 0; i < hop; ++i) {
            x[i] = previous[i*channels+c] * window[i];
            x[i+hop] = incoming[i*channels+c] * window[i+hop];
        }
        fft(x, false);
        for (int k = 0; k <= hop; ++k) power[k] += std::norm(x[k]);
    }
    updateMask();
    for (int c = 0; c < channels; ++c) {
        Complex* x = bins.data() + c*n;
        for (int k = 0; k < n; ++k) x[k] *= mask[std::min(k,n-k)];
        fft(x, true);
        for (int i = 0; i < hop; ++i) {
            int j = i*channels+c;
            float wet = overlap[j] + x[i].real() * window[i] / n;
            overlap[j] = x[i+hop].real() * window[i+hop] / n;
            block[j] = wet;
        }
    }
}

float Engine::level(int frames) {
    float energy = 0, before = 0, peak = 0;
    for (int i = 0; i < frames*channels; ++i) {
        float x = block[i];
        energy += x*x;
        before += previous[i]*previous[i];
        peak = std::max(peak, std::abs(x));
    }
    if (!options.mode) {
        gainDb = 0; limiter = 1;
        return 1;
    }
    // Base the gain on the louder measurement to avoid undoing denoising.
    float rmsDb = 10 * std::log10(std::max(energy, before) / (frames*channels) + 1e-12f);
    const int mode = options.mode;
    float amount = mode == 1 ? 0.5f : mode == 2 ? 0.8f : 0.94f;
    float target = mode == 3 ? -29.f : -26.f;
    float desired = std::min(3.f * mode + 3, (target - rmsDb) * amount);
    // Never raise quiet gaps. Gradually remove any boost during silence.
    float gate = std::clamp((rmsDb + 56.f) / 14.f, 0.f, 1.f);
    if (desired > 0) {
        float retained = energy / (before + 1e-12f);
        desired *= gate * std::clamp((retained - 0.32f) / 0.55f, 0.f, 1.f);
    }
    if (rmsDb < -56) desired = std::min(0.f, gainDb);
    float dt = float(frames) / rate;
    float tau = desired < gainDb ? 0.018f : 0.55f;
    if (elapsed == 0) gainDb = std::min(0.f, desired);
    // A sudden loud block must not inherit the full boost of the previous whisper.
    gainDb = std::min(gainDb, desired + 5.f);
    gainDb += (desired - gainDb) * (1 - std::exp(-dt/tau));
    float gain = dbGain(gainDb);
    float ceiling = dbGain(float(options.ceilingDb));
    limiter = std::min(ceiling / (peak * gain + 1e-9f),
                       1 - (1 - limiter) * std::exp(-dt/0.22f));
    elapsed += frames;
    return gain * limiter * std::min(1.f, elapsed/(rate * 0.09f));
}

// Interpolate between gains bounded by both adjacent hops. Looking one hop
// ahead attenuates a transient before its first sample, with no inserted PCM.
int Engine::emit(int16_t* out, float nextGain) {
    if (!pendingFrames) return 0;
    float right = std::min(pendingGain, nextGain);
    for (int i = 0; i < pendingFrames; ++i) {
        float g = leftGain + (right - leftGain) * (float(i) / pendingFrames);
        for (int c = 0; c < channels; ++c) {
            int j = i*channels+c;
            out[j] = int16_t(std::lrint(std::clamp(pending[j]*g*32768, -32768.f, 32767.f)));
        }
    }
    leftGain = right;
    return pendingFrames;
}

int Engine::step(int frames, int16_t* out) {
    if (options.noiseDb || options.sample || blend > 0) {
        spectrum();
        for (int i = 0; i < hop; ++i) {
            blend = std::clamp(blend + (options.noiseDb ? 1.f : -1.f) / hop, 0.f, 1.f);
            for (int c = 0; c < channels; ++c) {
                int j = i*channels+c;
                block[j] = previous[j] + (block[j] - previous[j]) * blend;
            }
        }
    } else block = previous;
    int written = 0;
    if (previousFrames) {
        float gain = level(previousFrames);
        if (!pendingFrames && !options.mode) leftGain = 1;
        written = emit(out, gain);
        pending.swap(block);
        pendingGain = gain;
        pendingFrames = previousFrames;
    }
    previous.swap(incoming);
    previousFrames = frames;
    filled = 0;
    return written;
}

int Engine::process(const int16_t* input, int frames, int16_t* output, Settings settings) {
    configure(settings);
    int written = 0;
    for (int i = 0; i < frames; ++i) {
        for (int c = 0; c < channels; ++c) {
            float x = *input++ / 32768.f;
            if (options.highPass) x = filters[0].run(x,c);
            if (options.hum < 0 && c == 0) detectHum(x);
            if (humHz) for (int f = 1; f <= 4; ++f) x = filters[f].run(x,c);
            incoming[filled*channels+c] = x;
        }
        if (++filled == hop) written += step(hop, output + written*channels);
    }
    return written;
}

int Engine::drain(int16_t* out) {
    int written = 0;
    if (filled) {
        std::fill(incoming.begin()+filled*channels, incoming.end(), 0);
        written = step(filled, out);
    }
    std::fill(incoming.begin(), incoming.end(), 0);
    written += step(0, out + written*channels);
    written += emit(out + written*channels, pendingGain);
    pendingFrames = 0;
    return written;
}
