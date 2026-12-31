#!/usr/bin/env bash
# Corre en el emulador de CI: instala las APK, ejecuta las pruebas instrumentadas y graba la
# demo automatizada con screenrecord. Uso: ci-emulator.sh <dir-con-apks> <dir-salida> [fases]
# fases: «pruebas», «interfaz», «demo» y/o «liviana» separadas por comas (por defecto, las tres primeras;
# «liviana» necesita además Trazo.apk en <dir-con-apks>).
set -uo pipefail
APKS="${1:-output}"
OUT="${2:-output/emulator}"
FASES="${3:-pruebas,interfaz,demo}"
has() { [[ ",$FASES," == *",$1,"* ]]; }
# Los dos trabajos del emulador publican en la misma rama: lo común lleva la fase en el nombre.
SUF="$(echo "$FASES" | tr , -)"
mkdir -p "$OUT"
instrument_fail=0
format_fail=0
light_fail=0
RUNNER="io.trazo.test/androidx.test.runner.AndroidJUnitRunner"

adb wait-for-device

# Un emulador recién arrancado en un host cargado puede dejar encima de todo un diálogo del
# sistema («System UI no responde»), el panel de notificaciones o el bloqueo: se tragan los
# toques inyectados aunque la inyección «funcione». Sin diálogos de error (un ANR posterior
# cierra el proceso), sin bloqueo y con la pantalla siempre encendida.
adb shell settings put global hide_error_dialogs 1 || true
adb shell locksettings set-disabled true || true
adb shell svc power stayon true || true

# Sin la sección «LAST ANR» de dumpsys: guarda el foco del momento del último ANR (null tras uno
# en el arranque) y `settle` esperaba en vano.
focus() { timeout 15 adb shell dumpsys window 2>/dev/null | tr -d '\r' | awk '/^WINDOW MANAGER /{skip = /LAST ANR/} !skip && /mCurrentFocus|mFocusedApp/'; }
anrs() { timeout 15 adb shell dumpsys dropbox 2>/dev/null | grep -E '_anr|_crash' | tail -n 20; }
diag() {
  echo "-- $1: carga $(timeout 15 adb shell cat /proc/loadavg | tr -d '\r'); $(timeout 15 adb shell dumpsys power 2>/dev/null | grep -oE 'mWakefulness=[A-Za-z]+' | head -n 1)"
  focus
}
# Lo que hay en la ventana activa, un control por línea.
# Solo sin instrumentación en curso: `uiautomator dump` choca con UiAutomation.
screen() { timeout 20 adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb shell cat /sdcard/ui.xml | tr '>' '\n'; }
# Toca el primer control de la ventana activa que tenga el atributo $1, escrito como sale en el volcado.
tap_node() {
  local b
  b="$(screen | grep -F -- "$1" | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -n 1 | grep -oE '[0-9]+')" || return 1
  set -- $b
  [ $# -eq 4 ] && timeout 10 adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
}
# Espera a que el foco sea de una app y no de un diálogo del sistema, el panel o el bloqueo, y
# cierra lo que se interponga. $1 = mínimo de vueltas antes de darlo por estable.
settle() {
  local min="${1:-1}" good=0 bad=0 i f
  for i in $(seq 1 45); do
    timeout 10 adb shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
    timeout 10 adb shell wm dismiss-keyguard >/dev/null 2>&1 || true
    f="$(focus | grep mCurrentFocus)"
    if [ -z "$f" ] || echo "$f" | grep -qE 'Not Responding|Application Error|NotificationShade|Keyguard|=null'; then
      echo "Esperando sistema estable ($i): ${f:-sin foco}"
      if echo "$f" | grep -qE 'Not Responding|Application Error'; then
        bad=$((bad + 1))
        [ "$bad" -ge 2 ] && { tap_node 'resource-id="android:id/aerr_wait"' || tap_node 'resource-id="android:id/aerr_close"' || true; }
      fi
      # El broadcast es ordenado y espera a SystemUI: con SystemUI colgado puede bloquear.
      [ $((i % 3)) -eq 1 ] && { timeout 8 adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true; }
      timeout 10 adb shell cmd statusbar collapse >/dev/null 2>&1 || true
      good=0
    else
      good=$((good + 1))
      if [ "$good" -ge 3 ] && [ "$i" -ge "$min" ]; then echo "Sistema estable: $f"; return 0; fi
    fi
    sleep 2
  done
  echo "AVISO: el sistema no se estabilizó; se sigue igual"
}
failure_diag() {
  echo "== Diagnóstico =="; diag "al fallar"
  anrs
  timeout 30 adb logcat -d -b events 2>/dev/null | grep -E 'input_focus|input_interaction|am_anr|am_crash' | tail -n 60
  timeout 30 adb logcat -d 2>/dev/null | grep -iE 'ANR in|not responding|FATAL EXCEPTION|untrusted touch|trazo' | tail -n 60
  timeout 30 adb exec-out screencap -p > "$OUT/fallo-pantalla-$SUF.png" 2>/dev/null || true
  timeout 20 adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb shell cat /sdcard/ui.xml | head -c 4000; echo
}

{
  echo "Fecha: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "Modelo: $(adb shell getprop ro.product.model | tr -d '\r')"
  echo "Android: $(adb shell getprop ro.build.version.release | tr -d '\r') (API $(adb shell getprop ro.build.version.sdk | tr -d '\r'))"
  echo "Pantalla: $(adb shell wm size | tr -d '\r') / $(adb shell wm density | tr -d '\r')"
  echo "Tipo: EMULADOR (eventos de lápiz sintetizados; no es S Pen físico)"
} | tee "$OUT/dispositivo-$SUF.txt"

echo "== Estado del sistema =="
anrs
settle 10
diag "antes de instalar"

adb install -r -t "$APKS/Trazo-debug.apk" || exit 1
adb install -r -t "$APKS/Trazo-debug-androidTest.apk" || exit 1

# Sin red: las funciones centrales deben operar offline (T21).
adb shell svc wifi disable || true
adb shell svc data disable || true

if has pruebas; then
echo "== Pruebas instrumentadas =="
diag "antes de pruebas"
adb shell am instrument -w -e class io.trazo.app.EditorInstrumentedTest,io.trazo.app.ExportInstrumentedTest,io.trazo.app.ParametricExportInstrumentedTest,io.trazo.app.PageHistoryInstrumentedTest,io.trazo.app.AiChatInstrumentedTest "$RUNNER" | tee "$OUT/pruebas-instrumentadas.txt"
instrument_rc=${PIPESTATUS[0]}
echo "instrumentation exit_status=$instrument_rc" | tee -a "$OUT/pruebas-instrumentadas.txt"
[ "$instrument_rc" -eq 0 ] || instrument_fail=1
diag "tras pruebas"
fi

# Capturas de la interfaz (lista, editor, paneles, biblioteca, preferencias, tema oscuro). Bloquea:
# si un control no aparece, la interfaz cambió o se rompió y la APK no se da por validada. Va antes
# de la demo grabada, con el emulador fresco: después de grabar el emulador llegó a cerrarse solo.
if has interfaz; then
echo "== Recorrido de la interfaz =="
timeout 20 adb shell am force-stop io.trazo || true
settle 1
# El logcat corre en el host durante el recorrido: si el emulador se cae, la causa queda guardada.
timeout 480 adb logcat -v time > "$OUT/logcat-interfaz.txt" 2>&1 &
LOGCAT=$!
timeout 420 adb shell am instrument -w -e class io.trazo.app.GuiTourTest#tourOfTheInterface "$RUNNER" | tee "$OUT/interfaz.txt"
instrument_rc=${PIPESTATUS[0]}
echo "instrumentation exit_status=$instrument_rc" | tee -a "$OUT/interfaz.txt"
[ "$instrument_rc" -eq 0 ] || instrument_fail=1
kill $LOGCAT 2>/dev/null || true
# Si el emulador se cae, cada `adb` queda «waiting for device» hasta que se cancela el job y no
# se sube nada: de acá en adelante todo con tope y, sin dispositivo, se informa y se termina.
if [ "$(timeout 20 adb get-state 2>/dev/null)" != "device" ]; then
  echo "FALLÓ: se perdió el emulador durante el recorrido de la interfaz" | tee -a "$OUT/interfaz.txt"
  grep -iE 'FATAL|ANR in|lowmemorykiller|Out of memory|Killing' "$OUT/logcat-interfaz.txt" | tail -n 40
  tail -n 40 "$OUT/logcat-interfaz.txt"
  exit 1
fi
for f in $(timeout 20 adb shell ls /data/local/tmp 2>/dev/null | tr -d '\r' | grep -E '^trazo-gui-.*[.]png$'); do
  timeout 30 adb pull "/data/local/tmp/$f" "$OUT/$f" || true
done

# El selector de color va en su propia corrida: llegó a tumbar el emulador, y así las capturas del
# recorrido ya están bajadas si vuelve a pasar.
echo "== Selector de color =="
timeout 20 adb shell am force-stop io.trazo || true
settle 1
timeout 200 adb logcat -v time > "$OUT/logcat-selector-color.txt" 2>&1 &
LOGCAT=$!
timeout 180 adb shell am instrument -w -e class io.trazo.app.GuiTourTest#colorPicker "$RUNNER" | tee "$OUT/selector-color.txt"
instrument_rc=${PIPESTATUS[0]}
echo "instrumentation exit_status=$instrument_rc" | tee -a "$OUT/selector-color.txt"
[ "$instrument_rc" -eq 0 ] || instrument_fail=1
kill $LOGCAT 2>/dev/null || true
if [ "$(timeout 20 adb get-state 2>/dev/null)" != "device" ]; then
  echo "FALLÓ: se perdió el emulador al abrir el selector de color" | tee -a "$OUT/selector-color.txt"
  grep -iE 'FATAL|ANR in|lowmemorykiller|Out of memory|Killing|SIGSEGV|SIGABRT' "$OUT/logcat-selector-color.txt" | tail -n 40
  tail -n 60 "$OUT/logcat-selector-color.txt"
  exit 1
fi
timeout 30 adb pull /data/local/tmp/trazo-gui-13-selector-color.png "$OUT/trazo-gui-13-selector-color.png" || true

# Formatos de pantalla: el mismo emulador con otra resolución y densidad. No bloquea (la APK ya se
# validó arriba); deja las capturas para revisar teléfono, tableta y PC.
echo "== Formatos de pantalla =="
for spec in telefono:1080x2400:420 telefono-horizontal:2400x1080:420 tableta:1600x2560:320 tableta-horizontal:2560x1600:320 pc:1920x1080:160; do
  IFS=: read -r ff size dens <<< "$spec"
  timeout 20 adb shell am force-stop io.trazo || true
  timeout 20 adb shell wm size "$size" || true
  timeout 20 adb shell wm density "$dens" || true
  settle 1
  echo "-- $ff: $size @ $dens dpi" | tee -a "$OUT/formatos.txt" "$OUT/formato-$ff.txt"
  timeout 180 adb shell am instrument -w -e formato "$ff" -e class io.trazo.app.GuiTourTest#formFactor "$RUNNER" | tee -a "$OUT/formatos.txt" "$OUT/formato-$ff.txt"
  format_rc=${PIPESTATUS[0]}
  echo "formato exit_status=$format_rc" | tee -a "$OUT/formatos.txt" "$OUT/formato-$ff.txt"
  [ "$format_rc" -eq 0 ] || format_fail=1
  [ "$(timeout 20 adb get-state 2>/dev/null)" != "device" ] && { echo "AVISO: se perdió el emulador en $ff" | tee -a "$OUT/formatos.txt"; format_fail=1; break; }
  for n in 1-cuadernos 2-editor 3-pluma; do
    timeout 30 adb pull "/data/local/tmp/trazo-formato-$ff-$n.png" "$OUT/trazo-formato-$ff-$n.png" || true
  done
done
timeout 20 adb shell wm size reset || true
timeout 20 adb shell wm density reset || true
fi

if has demo; then
echo "== Demo grabada =="
timeout 20 adb shell am force-stop io.trazo || true
settle 1
adb shell rm -f /sdcard/trazo-demo.mp4
adb shell screenrecord --bit-rate 6000000 --time-limit 175 /sdcard/trazo-demo.mp4 &
REC=$!
sleep 3
timeout 600 adb shell am instrument -w -e class io.trazo.app.DemoExerciseTest "$RUNNER" | tee "$OUT/demo.txt"
instrument_rc=${PIPESTATUS[0]}
echo "instrumentation exit_status=$instrument_rc" | tee -a "$OUT/demo.txt"
[ "$instrument_rc" -eq 0 ] || instrument_fail=1
diag "tras demo"
sleep 2
adb shell pkill -INT screenrecord || true
wait $REC || true
sleep 4
timeout 120 adb pull /sdcard/trazo-demo.mp4 "$OUT/demo-real-android-emulador.mp4" || true
for f in trazo-demo-1-integral trazo-demo-2-integral-resuelta trazo-demo-3-final trazo-demo-4-ensenar trazo-demo-5-aprendido; do
  timeout 30 adb pull "/data/local/tmp/$f.png" "$OUT/$f.png" || true
done

if [ "$(timeout 20 adb get-state 2>/dev/null)" != "device" ]; then
  echo "FALLÓ: se perdió el emulador durante la demo" | tee -a "$OUT/demo.txt"
  exit 1
fi
fi

# La APK que se usa todos los días (sin depurar), instalada encima de la de pruebas: tiene que encontrar los
# cuadernos, abrir uno y dejar escribir. De paso mide cuánto tarda en abrir cada una.
if has liviana; then
echo "== APK liviana =="
log() { echo "$*" | tee -a "$OUT/liviana.txt"; }
fail() { log "FALLÓ: $*"; light_fail=1; }
# Espera hasta 30 s a que en pantalla haya algo con el atributo $1.
wait_node() { local i; for i in $(seq 1 15); do screen | grep -qF -- "$1" && return 0; sleep 2; done; return 1; }
# «+1s234ms» → 1234
millis() { sed -E 's/^\+//; s/^([0-9]+)s([0-9]+)ms$/\1 \2/; s/^([0-9]+)ms$/0 \1/' <<< "$1" | awk 'NF == 2 { print $1 * 1000 + $2 }'; }
# Cinco arranques en frío: hasta el primer cuadro y hasta tener los cuadernos puestos.
cold() {
  local i first full="" firsts="" fulls=""
  for i in 1 2 3 4 5; do
    timeout 20 adb shell am force-stop io.trazo
    timeout 20 adb logcat -c
    sleep 3
    first="$(timeout 60 adb shell am start -W -n io.trazo/io.trazo.app.MainActivity | tr -d '\r' | sed -n 's/^TotalTime: //p')"
    for _ in 1 2 3 4 5 6 7 8 9 10; do
      sleep 1
      full="$(timeout 20 adb logcat -d | tr -d '\r' | grep -oE 'Fully drawn io[.]trazo/[^:]*: [+][0-9sm]+' | tail -n 1 | grep -oE '[+][0-9sm]+$')"
      [ -n "$full" ] && break
    done
    firsts="$firsts $first"; fulls="$fulls $(millis "$full")"
  done
  median() { tr ' ' '\n' <<< "$1" | grep -E '^[0-9]+$' | sort -n | awk '{ v[NR] = $1 } END { print NR ? v[int((NR + 1) / 2)] : "?" }'; }
  log "$1: primer cuadro $(median "$firsts") ms, cuadernos a la vista $(median "$fulls") ms (en frío:$firsts /$fulls)"
}

# Los tres cuadernos de muestra los deja la de pruebas.
timeout 180 adb shell am instrument -w -e formato liviana -e class io.trazo.app.GuiTourTest#formFactor "$RUNNER" | tee "$OUT/liviana.txt"
grep -q "^OK (" "$OUT/liviana.txt" || fail "no se pudieron crear los cuadernos de muestra"
settle 1
cold "De pruebas (debug)"

LIGHT="$APKS/Trazo.apk"
if ! adb shell getprop ro.product.cpu.abilist | grep -q arm64-v8a; then
  # Este emulador no ejecuta arm64: se prueba la misma APK sin las bibliotecas nativas (solo las usa la IA local).
  tools="$(ls -d "${ANDROID_HOME:-$ANDROID_SDK_ROOT}"/build-tools/* | sort -V | tail -n 1)"
  LIGHT="$(mktemp -d)/Trazo.apk"
  cp "$APKS/Trazo.apk" "$LIGHT.tmp" && zip -q -d "$LIGHT.tmp" 'lib/*' && "$tools/zipalign" -f 4 "$LIGHT.tmp" "$LIGHT" &&
    "$tools/apksigner" sign --ks app/debug.keystore --ks-pass pass:android "$LIGHT"
  log "Emulador sin arm64: se instala sin bibliotecas nativas"
fi
timeout 20 adb shell am force-stop io.trazo
adb install -r "$LIGHT" || fail "no se instala encima de la de pruebas"
adb shell dumpsys package io.trazo | grep -E '^ *(pkgFlags|flags)=' | grep -q DEBUGGABLE && fail "la APK liviana es de depuración"
timeout 20 adb logcat -c
timeout 60 adb shell am start -W -n io.trazo/io.trazo.app.MainActivity
if wait_node 'text="Cálculo I"'; then
  timeout 30 adb exec-out screencap -p > "$OUT/trazo-liviana-1-cuadernos.png"
  tap_node 'text="Cálculo I"'
  if wait_node 'content-desc="Pluma"'; then
    screen | grep -F 'content-desc="Deshacer"' | grep -q 'enabled="true"' && fail "«Deshacer» ya estaba prendido al abrir"
    timeout 20 adb shell input stylus swipe 300 1500 800 1700 600
    sleep 2
    screen | grep -F 'content-desc="Deshacer"' | grep -q 'enabled="true"' || fail "el lápiz no escribe"
    timeout 30 adb exec-out screencap -p > "$OUT/trazo-liviana-2-editor.png"
  else
    fail "no abre un cuaderno"
  fi
else
  fail "no muestra los cuadernos que había"
fi
timeout 30 adb shell pidof io.trazo >/dev/null || fail "se cerró"
timeout 60 adb logcat -d > "$OUT/logcat-liviana-uso.txt"
grep -A 12 "FATAL EXCEPTION" "$OUT/logcat-liviana-uso.txt" | grep -q "Process: io.trazo" && fail "se cerró con un error"
cold "Liviana recién instalada"
# Lo que Android hace solo la primera noche que el equipo queda cargando.
timeout 60 adb shell am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE io.trazo/androidx.profileinstaller.ProfileInstallReceiver
timeout 300 adb shell cmd package compile -m speed-profile -f io.trazo || fail "Android no pudo compilarla"
cold "Liviana ya optimizada por Android"
fi
timeout 60 adb logcat -d -t 2000 > "$OUT/logcat-$SUF.txt" || true

status=$((instrument_fail | format_fail))
[ "$light_fail" -eq 0 ] || status=1
logs=()
has pruebas && logs+=(pruebas-instrumentadas.txt)
has interfaz && logs+=(interfaz.txt selector-color.txt)
has demo && logs+=(demo.txt)
for f in "${logs[@]}"; do
  if grep -q "FAILURES!!!" "$OUT/$f" || ! grep -q "^OK (" "$OUT/$f"; then
    echo "FALLÓ: $f"; status=1
  fi
done
# Las pruebas pueden decir OK y aun así faltar la evidencia: sin las 13 capturas o sin video la
# APK tampoco se da por validada.
if has interfaz; then
  gui=$(ls "$OUT"/trazo-gui-*.png 2>/dev/null | wc -l)
  [ "$gui" -ge 13 ] || { echo "FALLÓ: hay $gui capturas de la interfaz, se esperaban 13"; status=1; }
  formats_png=$(ls "$OUT"/trazo-formato-*.png 2>/dev/null | wc -l)
  [ "$formats_png" -ge 15 ] || { echo "FALLÓ: hay $formats_png capturas de formatos, se esperaban 15"; status=1; }
fi
if has demo; then
  [ -s "$OUT/demo-real-android-emulador.mp4" ] || { echo "FALLÓ: falta el video de la demo"; status=1; }
fi
[ $status -ne 0 ] && failure_diag
# El runner a veces no ve salir a qemu tras «emu kill» y el job cuelga hasta el tope: si sigue vivo al minuto, se mata.
nohup setsid bash -c 'sleep 60; pkill -9 -f qemu-system' >/dev/null 2>&1 &
exit $status
