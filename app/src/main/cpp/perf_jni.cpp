// Mediciones finas del procesador y de la memoria para la prueba de rendimiento de Trazo, y la
// ubicación de hilos en núcleos concretos (sched_setaffinity). Sin dependencias: libtrazo_perf.so es
// chica y se carga aunque la IA local no esté.

#include <jni.h>
#include <sched.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <random>
#include <thread>
#include <vector>

namespace {

using steady = std::chrono::steady_clock;

double ns_since(steady::time_point start) {
    return std::chrono::duration<double, std::nano>(steady::now() - start).count();
}

std::vector<int> to_cpus(JNIEnv * env, jintArray array) {
    std::vector<int> out;
    if (array == nullptr) return out;
    const jsize n = env->GetArrayLength(array);
    out.resize(static_cast<size_t>(n));
    if (n > 0) env->GetIntArrayRegion(array, 0, n, reinterpret_cast<jint *>(out.data()));
    return out;
}

bool pin_current(const std::vector<int> & cpus) {
    if (cpus.empty()) return false;
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int c : cpus) if (c >= 0 && c < CPU_SETSIZE) CPU_SET(c, &set);
    return sched_setaffinity(0, sizeof(set), &set) == 0;
}

std::vector<int> current_cpus() {
    std::vector<int> out;
    cpu_set_t set;
    CPU_ZERO(&set);
    if (sched_getaffinity(0, sizeof(set), &set) != 0) return out;
    for (int c = 0; c < CPU_SETSIZE; ++c) if (CPU_ISSET(c, &set)) out.push_back(c);
    return out;
}

/** Memoria alineada a 128 bytes (el doble de la línea de caché de los núcleos ARM actuales). */
struct Aligned {
    void * ptr = nullptr;
    explicit Aligned(size_t bytes) {
        if (posix_memalign(&ptr, 128, std::max<size_t>(bytes, 128)) != 0) ptr = nullptr;
    }
    ~Aligned() { free(ptr); }
    Aligned(const Aligned &) = delete;
    Aligned & operator=(const Aligned &) = delete;
};

volatile uint64_t g_sink = 0;

/** Suma 64 bits a la vez con cuatro acumuladores: el compilador lo vectoriza (NEON en arm64). */
uint64_t read_sum(const uint64_t * data, size_t words) {
    uint64_t a = 0, b = 0, c = 0, d = 0;
    size_t i = 0;
    for (; i + 4 <= words; i += 4) {
        a += data[i];
        b += data[i + 1];
        c += data[i + 2];
        d += data[i + 3];
    }
    for (; i < words; ++i) a += data[i];
    return a ^ b ^ c ^ d;
}

} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_io_trazo_app_perf_NativePerf_nativePin(JNIEnv * env, jclass, jintArray cpus) {
    return pin_current(to_cpus(env, cpus)) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_io_trazo_app_perf_NativePerf_nativeAffinity(JNIEnv * env, jclass) {
    const std::vector<int> cpus = current_cpus();
    jintArray out = env->NewIntArray(static_cast<jsize>(cpus.size()));
    if (out != nullptr && !cpus.empty()) env->SetIntArrayRegion(out, 0, static_cast<jsize>(cpus.size()), cpus.data());
    return out;
}

extern "C" JNIEXPORT jint JNICALL
Java_io_trazo_app_perf_NativePerf_nativeCurrentCpu(JNIEnv *, jclass) {
    return sched_getcpu();
}

/**
 * Latencia de un acceso a memoria, en ns: recorre [bytes] siguiendo punteros en orden aleatorio (una
 * línea de 64 bytes por salto), así el prefetcher no adivina. Con tamaños crecientes se ven los
 * escalones de L1, L2, L3, la caché del sistema (SLC) y la RAM.
 */
extern "C" JNIEXPORT jdouble JNICALL
Java_io_trazo_app_perf_NativePerf_nativeChaseNs(JNIEnv *, jclass, jlong bytes, jlong steps) {
    constexpr size_t kLine = 64;
    const size_t lines = std::max<size_t>(2, static_cast<size_t>(bytes) / kLine);
    Aligned buffer(lines * kLine);
    if (buffer.ptr == nullptr) return -1.0;
    auto * base = static_cast<uint8_t *>(buffer.ptr);
    std::vector<uint32_t> order(lines);
    for (size_t i = 0; i < lines; ++i) order[i] = static_cast<uint32_t>(i);
    std::mt19937 rng(7);
    std::shuffle(order.begin(), order.end(), rng);
    for (size_t i = 0; i < lines; ++i) {
        void ** slot = reinterpret_cast<void **>(base + static_cast<size_t>(order[i]) * kLine);
        *slot = base + static_cast<size_t>(order[(i + 1) % lines]) * kLine;
    }
    void ** p = reinterpret_cast<void **>(base + static_cast<size_t>(order[0]) * kLine);
    // Una vuelta entera para traer los datos a la caché que corresponda.
    for (size_t i = 0; i < lines; ++i) p = reinterpret_cast<void **>(*p);
    const int64_t n = std::max<int64_t>(8, steps) / 8 * 8;
    const auto start = steady::now();
    for (int64_t i = 0; i < n; i += 8) {
        p = reinterpret_cast<void **>(*p); p = reinterpret_cast<void **>(*p);
        p = reinterpret_cast<void **>(*p); p = reinterpret_cast<void **>(*p);
        p = reinterpret_cast<void **>(*p); p = reinterpret_cast<void **>(*p);
        p = reinterpret_cast<void **>(*p); p = reinterpret_cast<void **>(*p);
    }
    const double ns = ns_since(start);
    g_sink = g_sink + reinterpret_cast<uintptr_t>(p);
    return ns / static_cast<double>(n);
}

/**
 * Ancho de banda en GB/s con un hilo por núcleo de [cpus] (o uno sin fijar si está vacío), cada uno sobre
 * su propio bloque de [bytes_per_thread]. kind: 0 = leer, 1 = escribir, 2 = copiar (cuenta lectura + escritura).
 */
extern "C" JNIEXPORT jdouble JNICALL
Java_io_trazo_app_perf_NativePerf_nativeBandwidthGBs(JNIEnv * env, jclass, jintArray cpus_array,
                                                      jlong bytes_per_thread, jint reps, jint kind) {
    std::vector<int> cpus = to_cpus(env, cpus_array);
    const size_t threads = std::max<size_t>(1, cpus.size());
    const size_t words = std::max<size_t>(64, static_cast<size_t>(bytes_per_thread) / 8);
    const int rounds = std::max(1, static_cast<int>(reps));
    std::atomic<int> ready{0};
    std::atomic<bool> go{false};
    std::atomic<bool> failed{false};
    std::vector<double> busy_ns(threads, 0.0);
    std::vector<std::thread> workers;
    workers.reserve(threads);
    for (size_t t = 0; t < threads; ++t) {
        workers.emplace_back([&, t] {
            if (!cpus.empty()) pin_current({cpus[t]});
            Aligned src(words * 8);
            Aligned dst(kind == 2 ? words * 8 : 0);
            if (src.ptr == nullptr || (kind == 2 && dst.ptr == nullptr)) { failed.store(true); ready.fetch_add(1); return; }
            auto * s = static_cast<uint64_t *>(src.ptr);
            for (size_t i = 0; i < words; ++i) s[i] = i;
            if (kind == 2) std::memset(dst.ptr, 0, words * 8);
            ready.fetch_add(1);
            while (!go.load(std::memory_order_acquire)) std::this_thread::yield();
            const auto start = steady::now();
            uint64_t acc = 0;
            for (int r = 0; r < rounds; ++r) {
                if (kind == 0) acc += read_sum(s, words);
                else if (kind == 1) std::memset(s, r & 0xff, words * 8);
                else std::memcpy(dst.ptr, s, words * 8);
            }
            busy_ns[t] = ns_since(start);
            g_sink = g_sink + acc;
        });
    }
    while (ready.load() < static_cast<int>(threads)) std::this_thread::yield();
    go.store(true, std::memory_order_release);
    for (auto & w : workers) w.join();
    const double per_round = static_cast<double>(words) * 8.0 * (kind == 2 ? 2.0 : 1.0);
    const double total = per_round * rounds * static_cast<double>(threads);
    // Todos arrancan juntos: el total se reparte en el tiempo del hilo más lento.
    const double slowest = *std::max_element(busy_ns.begin(), busy_ns.end());
    return !failed.load() && slowest > 0 ? total / slowest : -1.0; // bytes/ns = GB/s
}

/**
 * Latencia entre dos núcleos, en ns por viaje de ida: dos hilos fijados en [cpu_a] y [cpu_b] se pasan un
 * contador por una línea de caché compartida. Muestra qué núcleos comparten caché y cuánto cuesta
 * coordinar hilos de la IA entre clústeres.
 */
extern "C" JNIEXPORT jdouble JNICALL
Java_io_trazo_app_perf_NativePerf_nativePingPongNs(JNIEnv *, jclass, jint cpu_a, jint cpu_b, jint iterations) {
    struct alignas(128) Line { std::atomic<int64_t> value{0}; };
    Line line;
    const int64_t n = std::max(100, static_cast<int>(iterations));
    std::atomic<bool> ok{true};
    std::thread other([&] {
        if (!pin_current({cpu_b})) ok.store(false);
        for (int64_t i = 0; i < n; ++i) {
            const int64_t want = 2 * i + 1;
            while (line.value.load(std::memory_order_acquire) != want) {}
            line.value.store(want + 1, std::memory_order_release);
        }
    });
    if (!pin_current({cpu_a})) ok.store(false);
    // Calentar: que los dos hilos ya estén corriendo en sus núcleos.
    std::this_thread::sleep_for(std::chrono::milliseconds(2));
    const auto start = steady::now();
    for (int64_t i = 0; i < n; ++i) {
        const int64_t mine = 2 * i;
        while (line.value.load(std::memory_order_acquire) != mine) {}
        line.value.store(mine + 1, std::memory_order_release);
    }
    while (line.value.load(std::memory_order_acquire) != 2 * n) {}
    const double ns = ns_since(start);
    other.join();
    return ok.load() ? ns / (2.0 * static_cast<double>(n)) : -1.0;
}
