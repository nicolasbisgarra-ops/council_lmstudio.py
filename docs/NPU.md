# NPU con LiteRT-LM (S24 Ultra y Tab S11)

Trazo carga modelos `.litertlm` con LiteRT-LM (`com.google.ai.edge.litertlm:litertlm-android` 0.18.1, que pide
Kotlin 2.4). El orden es **NPU → GPU → CPU**: si el NPU no arranca, se pasa a la GPU, y si la GPU falla o cerró la
app antes (`BackendGuard`), a la CPU. La prueba de rendimiento prueba cada `.litertlm` en los tres motores por
separado y anota cuál corrió de verdad (`backend_used`) y por qué falló un motor (`load_note`).

## Qué falta para el NPU

El NPU necesita dos cosas que no vienen en el repositorio:

1. **Un modelo compilado para el chip.** Un `.litertlm` común corre en GPU y CPU, no en el NPU.
   - S24 Ultra (Snapdragon 8 Gen 3, `SM8650`): `Gemma3-1B-IT_q4_ekv1280_sm8650.litertlm`.
   - Tab S11 (`MT6991`, confirmar con `adb shell getprop ro.soc.model`): `Gemma3-1B-IT_q4_ekv1280_mt6991.litertlm`.
   - Están en Hugging Face, `litert-community/Gemma3-1B-IT`. Para bajarlos hay que iniciar sesión y aceptar el
     formulario de Gemma. Se importan en Ajustes › Modo IA › Modelos en la tableta.
2. **Las bibliotecas del fabricante, dentro de la app.**
   - Qualcomm: el SDK *Qualcomm AI Runtime (QAIRT)* desde el sitio de software de Qualcomm (pide cuenta y aceptar su
     licencia). De `lib/aarch64-android/`: `libQnnHtp.so`, `libQnnHtp*Stub.so`, `libQnnSystem.so`,
     `libQnnHtpPrepare.so`; de `lib/hexagon-v75/unsigned/`: `libQnnHtpV75Skel.so`.
   - MediaTek: el runtime NeuroPilot ya viene en el sistema del equipo.
   - Las dos marcas necesitan además la biblioteca de despacho de LiteRT (`libLiteRtDispatch_Qualcomm.so` o
     `libLiteRtDispatch_MediaTek.so`), que se compila desde el código de LiteRT
     (`litert/vendors/qualcomm/dispatch:dispatch_api_so`, `litert/vendors/mediatek/dispatch:dispatch_api_so`).

## Cómo se arma la biblioteca de despacho

`scripts/build-npu-libs.sh` clona LiteRT-LM v0.18.1 (la misma versión que usa la app), compila la biblioteca de
despacho con Bazel 7.6.1 y copia todo a `npu-libs/arm64-v8a`. Nunca baja un SDK por su cuenta: si falta la variable
del SDK, se detiene. Sin esas variables, Bazel bajaría solo QAIRT desde Qualcomm y NeuroPilot desde MediaTek, y
aceptar esas licencias le toca a quien arma la app.

```
export ANDROID_NDK_HOME=/ruta/al/ndk          # NDK r27 o el que pida LiteRT
QAIRT_SDK=/ruta/a/qairt/2.50.0.260828 bash scripts/build-npu-libs.sh qualcomm
NEURO_PILOT_SDK=/ruta/a/neuropilot   bash scripts/build-npu-libs.sh mediatek
```

- Qualcomm: usar QAIRT **2.50.0.260828**, la versión con la que LiteRT v0.18.1 se probó. Otra versión puede
  compilar pero fallar al cargar en el equipo.
- MediaTek: el SDK NeuroPilot (de MediaTek, con su licencia) hace falta solo para compilar el despacho; en el
  equipo se usa el runtime del sistema.
- Hace falta `bazel` o `bazelisk` en el PATH, y bastante espacio libre para la caché de Bazel.

`libQnnHtpV75Skel.so` es código del DSP Hexagon, no de ARM. La auditoría de la APK (`scripts/ci-abi-audit.py`)
lo acepta solo con ese nombre y la arquitectura Hexagon, y lista cada biblioteca que la APK lleva, así en la
compilación se ve si `libLiteRtDispatch_*` ya viene dentro del paquete de LiteRT-LM.

## Cómo se arma la APK con el NPU

```
./gradlew :app:assembleDebug -Ptrazo.npuLibs=$PWD/npu-libs
```

Sin `-Ptrazo.npuLibs` la APK no lleva bibliotecas del fabricante: LiteRT-LM intenta el NPU, no lo encuentra y sigue
en GPU. La prueba de rendimiento lista en `device.metrics.app_npu_libs` las que la APK tiene.

Fuente: guía de Google «Run LLMs using LiteRT-LM» (NPU), dic 2026.
