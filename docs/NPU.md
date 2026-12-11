# NPU con LiteRT-LM (S24 Ultra y Tab S11)

Trazo carga modelos `.litertlm` con LiteRT-LM (`com.google.ai.edge.litertlm:litertlm-android` 0.20.1, que pide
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

## Cómo se arma la APK con el NPU

```
npu-libs/arm64-v8a/libQnnHtp.so  (y las demás)
./gradlew :app:assembleDebug -Ptrazo.npuLibs=$PWD/npu-libs
```

Sin `-Ptrazo.npuLibs` la APK no lleva bibliotecas del fabricante: LiteRT-LM intenta el NPU, no lo encuentra y sigue
en GPU. La prueba de rendimiento lista en `device.metrics.app_npu_libs` las que la APK tiene.

Fuente: guía de Google «Run LLMs using LiteRT-LM» (NPU), dic 2026.
