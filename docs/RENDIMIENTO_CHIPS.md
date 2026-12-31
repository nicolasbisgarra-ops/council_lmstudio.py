# Rendimiento por chip: S24 Ultra y Tab S11

Qué tiene cada chip, qué hace Trazo con eso y qué mide la prueba de rendimiento para confirmarlo.
Los datos del fabricante son de referencia: manda lo que mide la prueba en el equipo (`cpu_topology`).

## Los dos chips

| | Galaxy S24 Ultra (Snapdragon 8 Gen 3, SM8650) | Galaxy Tab S11 (Dimensity 9400+, MT6991) |
|---|---|---|
| Núcleos | 1×X4 3,39 GHz, 3×A720 ~3,1 GHz, 2×A720 ~2,9 GHz, 2×A520 ~2,2 GHz | 1×X925 3,73 GHz, 3×X4 3,3 GHz, 4×A720 2,4 GHz |
| L2 | X4 hasta 2 MB, A720 512 KB | X925 2 MB, X4 1 MB, A720 512 KB |
| L3 compartida | 12 MB según Qualcomm; otras fuentes dicen 8 MB | 12 MB |
| Caché del sistema (SLC) | sin dato público claro | 10 MB |
| RAM | LPDDR5X 4800 MHz | LPDDR5X hasta 10.667 Mbps |
| GPU / NPU | Adreno 750 / Hexagon (QNN) | Immortalis-G925 MC12 / NPU 890 |

Fuentes: Android Authority («Snapdragon 8 Gen 3 explained»), Notebookcheck, página del Dimensity 9400+ de
MediaTek (dic 2026).

## Qué hace Trazo

- **IA en la CPU (llama.cpp):** los hilos quedan fijados en los núcleos más rápidos (`DeviceProfile.cpusForThreads`):
  en el S24 Ultra, X4 + 5×A720, sin los A520, que harían esperar a los demás en cada paso; en la Tab S11,
  los 8 (con calor, primero X925 + 3×X4). Comparten la L3, así que los pesos que lee un hilo le sirven al resto.
- **Hilos persistentes:** sin pool, ggml crea y destruye todos los hilos en cada token. Ahora se crean una vez
  al cargar el modelo (`ggml_threadpool`) y esperan el paso siguiente girando un momento antes de dormir.
  Si el calor baja los hilos, el pool se arma de nuevo con la cantidad nueva.
- **Calentamiento al cargar:** un paso vacío al cargar el modelo lee los pesos del disco a la memoria, así la
  primera respuesta no paga esa espera. La carga tarda un poco más; la primera respuesta, menos.
- **Tinta:** mientras el lápiz está apoyado, Trazo le informa al sistema (ADPF, Android 12+) cuánto tarda en cada
  cuadro el trabajo de tinta del hilo de la interfaz, contra un presupuesto de un tercio del cuadro. Si se pasa,
  el sistema sube la frecuencia o lo lleva a un núcleo grande.
  interfaz, para que suba la frecuencia o use un núcleo grande antes de que se note.
- **Guardado:** el hilo que escribe a disco corre con prioridad de fondo, para no quitarle tiempo al dibujo.

## Qué mide la prueba

- `cpu_topology` (nuevo): modelo de cada núcleo, cachés que informa el kernel, la tabla de arriba, y medido:
  - latencia de la memoria de 4 KB a 128 MB en un núcleo de cada clúster (`latency_ns`). Los saltos de la
    curva marcan el final de L1, L2, L3 y SLC (`steps_estimated_kb`);
  - ancho de banda de lectura, escritura y copia por clúster y con varios núcleos a la vez (`bandwidth`);
  - latencia entre núcleos del mismo clúster y de clústeres distintos (`core_to_core_ns`);
  - cálculo con un hilo fijado en cada clúster (`compute_per_cluster`).
- IA llama.cpp: además del barrido de hilos, `placement` compara tres formas de correr los mismos hilos:
  fijados con pool (lo que usa la app), sin fijar con pool, y como antes (sin fijar, sin pool, sin
  calentamiento). Cada una informa carga, primer pedido en frío, velocidad de lectura y escritura, y el
  tiempo de cada token (p50 y p99).
- Tinta en pantalla: una corrida igual a la de 2.500 trazos pero sin el aviso de CPU (`_noboost`), para ver
  si el aviso cambia los cuadros lentos. `cpu_boost_supported` dice si el equipo aceptó la sesión y
  `cpu_boost_reports` cuántos cuadros se informaron.
