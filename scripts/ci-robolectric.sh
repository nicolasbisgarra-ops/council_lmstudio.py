#!/usr/bin/env bash
# Deja en ~/.m2 las imágenes de Android que usan las pruebas de pantalla (Robolectric las toma de ahí). Maven Central
# a veces rechaza la descarga (429) y fallaban todas las pruebas: se prueba también su espejo, y vale solo la huella.
set -euo pipefail
BASE=org/robolectric/android-all-instrumented
REPO="${1:-$HOME/.m2/repository}"
SOURCES=(https://repo.maven.apache.org/maven2 https://maven-central.storage-download.googleapis.com/maven2)

get() { # versión extensión sha256
  local name="android-all-instrumented-$1.$2" dir="$REPO/$BASE/$1" src
  mkdir -p "$dir"
  if ! echo "$3  $dir/$name" | sha256sum -c --status 2>/dev/null; then
    for src in "${SOURCES[@]}" "${SOURCES[@]}"; do
      curl -fsSL --connect-timeout 20 -o "$dir/$name.part" "$src/$BASE/$1/$name" || continue
      if echo "$3  $dir/$name.part" | sha256sum -c --status; then mv "$dir/$name.part" "$dir/$name"; break; fi
      echo "Huella inesperada de $name en $src" >&2
    done
    rm -f "$dir/$name.part"
  fi
  echo "$3  $dir/$name" | sha256sum -c
  sha512sum "$dir/$name" | cut -d' ' -f1 > "$dir/$name.sha512"
}

get 14-robolectric-10818077-i7 pom 66fd972dda30382c94afc84414cdb62bfdd7a43ddd558ccda0f04a92ab9aea1a
get 14-robolectric-10818077-i7 jar 3fdac2d463f431c6b8d83b9d0ca739e795de75fffedee648c6761bd4bd864701
get 15-robolectric-12650502-i7 pom 240192e23c3804d261947eca9cc7de028fcd6955d7f97ab1a7cd3d1315019e71
get 15-robolectric-12650502-i7 jar 33c2d7cc4186d4605269d5d411fa1818972c5b30a9f70bfbbd3d430b076af52f
