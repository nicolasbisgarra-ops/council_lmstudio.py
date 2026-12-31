#!/usr/bin/env bash
# Arma las bibliotecas del NPU para Trazo (LiteRT-LM) en una carpeta lista para -Ptrazo.npuLibs.
#
#   QAIRT_SDK=/ruta/qairt/2.50.0.260828 bash scripts/build-npu-libs.sh qualcomm    # S24 Ultra (SM8650)
#   NEURO_PILOT_SDK=/ruta/neuro_pilot   bash scripts/build-npu-libs.sh mediatek    # Tab S11 (MT6991)
#   bash scripts/build-npu-libs.sh qualcomm mediatek                                # las dos
#
# Resultado: npu-libs/arm64-v8a/*.so. Después:
#   ./gradlew :app:assembleDebug -Ptrazo.npuLibs=$PWD/npu-libs
#
# Los SDK del fabricante tienen licencia propia: los baja y los acepta la persona, y este script solo usa la
# carpeta que le pasan. Nunca los descarga (Bazel los bajaría solo si la variable no está, por eso se exige).
# Requiere Linux x86_64, Bazel 7.6.1 (o bazelisk), el NDK de Android (ANDROID_NDK_HOME) y git.
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$PWD"

# Misma versión que la dependencia de app/build.gradle.kts: la biblioteca de despacho tiene que ser de la
# misma compilación de LiteRT que el motor que trae la APK.
LITERT_LM_TAG="v0.18.1"
QAIRT_VERSION="2.50.0.260828"   # la que pide esa versión de LiteRT (third_party/qairt/workspace.bzl)
OUT="${NPU_LIBS_OUT:-$ROOT/npu-libs}/arm64-v8a"
WORK="${NPU_WORK:-$ROOT/build/npu-work}"

die() { echo "ERROR: $*" >&2; exit 1; }

[ $# -gt 0 ] || die "indicá qualcomm, mediatek o las dos"
for vendor in "$@"; do
  case "$vendor" in
    qualcomm)
      [ -n "${QAIRT_SDK:-}" ] || die "falta QAIRT_SDK: la carpeta del Qualcomm AI Runtime SDK $QAIRT_VERSION que bajaste (docs/NPU.md)"
      [ -d "$QAIRT_SDK/lib/aarch64-android" ] || die "QAIRT_SDK no tiene lib/aarch64-android: $QAIRT_SDK"
      ;;
    mediatek)
      [ -n "${NEURO_PILOT_SDK:-}" ] || die "falta NEURO_PILOT_SDK: la carpeta del SDK NeuroPilot de MediaTek que bajaste (docs/NPU.md)"
      [ -d "$NEURO_PILOT_SDK" ] || die "NEURO_PILOT_SDK no existe: $NEURO_PILOT_SDK"
      ;;
    *) die "fabricante desconocido: $vendor (qualcomm o mediatek)" ;;
  esac
done
[ -n "${ANDROID_NDK_HOME:-}" ] || die "falta ANDROID_NDK_HOME (el NDK de Android)"
BAZEL="$(command -v bazelisk || command -v bazel || true)"
[ -n "$BAZEL" ] || die "falta bazel o bazelisk"

mkdir -p "$WORK" "$OUT"
if [ ! -d "$WORK/LiteRT-LM/.git" ]; then
  git clone --depth 1 --branch "$LITERT_LM_TAG" https://github.com/google-ai-edge/LiteRT-LM.git "$WORK/LiteRT-LM"
fi
cd "$WORK/LiteRT-LM"
[ "$(git describe --tags --exact-match 2>/dev/null || true)" = "$LITERT_LM_TAG" ] || die "$WORK/LiteRT-LM no está en $LITERT_LM_TAG"
echo "7.6.1" > .bazelversion

for vendor in "$@"; do
  case "$vendor" in
    qualcomm)
      LITERT_QAIRT_SDK="$QAIRT_SDK" "$BAZEL" build --config=android_arm64 \
        --repo_env=LITERT_QAIRT_SDK="$QAIRT_SDK" \
        @litert//litert/vendors/qualcomm/dispatch:dispatch_api_so
      cp -f bazel-bin/external/litert/litert/vendors/qualcomm/dispatch/libLiteRtDispatch_Qualcomm.so "$OUT/"
      # Bibliotecas de ejecución de QNN para el HTP v75 (Snapdragon 8 Gen 3). La Skel corre en el DSP:
      # LiteRT la busca en la carpeta de bibliotecas de la app.
      for lib in libQnnHtp.so libQnnHtpV75Stub.so libQnnSystem.so libQnnHtpPrepare.so; do
        cp -f "$QAIRT_SDK/lib/aarch64-android/$lib" "$OUT/"
      done
      cp -f "$QAIRT_SDK/lib/hexagon-v75/unsigned/libQnnHtpV75Skel.so" "$OUT/"
      ;;
    mediatek)
      LITERT_NEURO_PILOT_SDK="$NEURO_PILOT_SDK" "$BAZEL" build --config=android_arm64 \
        --repo_env=LITERT_NEURO_PILOT_SDK="$NEURO_PILOT_SDK" \
        @litert//litert/vendors/mediatek/dispatch:dispatch_api_so
      # El runtime NeuroPilot (libneuron*) ya está en el sistema del equipo; solo va el despacho de LiteRT.
      cp -f bazel-bin/external/litert/litert/vendors/mediatek/dispatch/libLiteRtDispatch_MediaTek.so "$OUT/"
      ;;
  esac
done

echo "Listo: $(ls "$OUT" | tr '\n' ' ')"
echo "Ahora: ./gradlew :app:assembleDebug -Ptrazo.npuLibs=$(dirname "$OUT")"
