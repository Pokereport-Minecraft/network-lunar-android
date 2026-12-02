#!/usr/bin/env bash
# Recorrido reproducible: lanzar Network Lunar, entrar al staging local y medir.
# Uso: sesion.sh ETIQUETA [SEGUNDOS]
# Requisitos: version.config con -Dluna.native.stageClient=true (el botón del menú solo puede ir a loopback),
# adb reverse tcp:25639, staging arrancado y la contraseña QA en %LOCALAPPDATA%\PokeReport-Mobile-QA\staging.
set -u
export MSYS_NO_PATHCONV=1
ETQ="$1"; SEG="${2:-300}"
SER=10ADB80S1S0027A
ADB="/c/Users/JUAN/PokeReport-Devkit/bin/adb.cmd -s $SER"
V="/storage/emulated/0/Android/data/online.pokereport.lunar/files/.minecraft/versions/Network Lunar Mobile Lite"
L="$V/logs/latest.log"
PASS="$(cygpath -u "$LOCALAPPDATA")/PokeReport-Mobile-QA/staging/qa-account-password.local"
OUT='C:\Users\JUAN\PokeReport-Devkit\reports\lunar-android-etapaA\mediciones'
log(){ echo "[$(date +%T)] $*"; }

$ADB shell "grep -q 'stageClient=true' '$V/ZalithLauncher/version.config'" || { log "FALTA la flag de staging: aborto"; exit 2; }
$ADB reverse tcp:25639 tcp:25639 >/dev/null
$ADB shell am force-stop online.pokereport.lunar; sleep 2
log "memoria antes: $($ADB shell "grep -E 'MemAvailable|SwapFree' /proc/meminfo" | tr -s ' ' | tr '\n' ' ')"
$ADB shell am start -n online.pokereport.lunar/com.movtery.zalithlauncher.ui.activities.SplashActivity >/dev/null; sleep 8
$ADB shell input tap 2014 960; t0=$(date +%s); log "lanzado"
sleep 20
while :; do
  [ -z "$($ADB shell pidof online.pokereport.lunar:game | tr -d '\r')" ] && { log "el juego se cerró"; exit 3; }
  first=$($ADB shell "head -1 '$L'" | grep -o '^\[[0-9:]*\]')
  [[ "$first" > "[$(date -d @$t0 +%H:%M:%S)]" ]] && $ADB shell "grep -q 'Game took' '$L'" && break
  [ $(( $(date +%s)-t0 )) -gt 900 ] && { log "tiempo agotado en el arranque"; exit 4; }
  sleep 10
done
log "$($ADB shell "grep 'Game took' '$L'" | tr -d '\r')"
sleep 5
$ADB shell input keyevent KEYCODE_TAB; sleep 1; $ADB shell input keyevent KEYCODE_DPAD_UP; sleep 2
$ADB shell input keyevent KEYCODE_ENTER; sleep 4
dest=$($ADB shell "grep 'Connecting to' '$L' | tail -1" | tr -d '\r'); log "$dest"
echo "$dest" | grep -q "127.0.0.1, 25639" || { log "destino inesperado: cierro"; $ADB shell am force-stop online.pokereport.lunar; exit 5; }
until $ADB shell "grep -qE 'PROF. OAK|disconnected with reason' '$L'"; do sleep 3; done
$ADB shell "grep -q 'disconnected with reason' '$L'" && { log "desconectado"; exit 6; }
sleep 8
for intento in 1 2 3; do
  $ADB shell input tap 1607 88; sleep 4
  $ADB shell input text "/login%s$(tr -d '\r\n' < "$PASS")" >/dev/null 2>&1; sleep 2
  $ADB shell input keyevent KEYCODE_ENTER; sleep 8
  $ADB shell "grep -q 'Te has autenticado' '$L'" && break
  $ADB shell input keyevent KEYCODE_ESCAPE; sleep 2
done
$ADB shell "grep -q 'Te has autenticado' '$L'" || { log "no se pudo iniciar sesión"; exit 7; }
log "autenticado; posición: se mide sin mover al jugador"
sleep 10
PATH="$(cygpath -u "$LOCALAPPDATA")/PokeReport-Mobile-QA/sdk/platform-tools:$PATH" \
  python -I "$(cygpath -w "$(cd "$(dirname "$0")" && pwd)/medir.py")" --serial $SER --segundos "$SEG" --etiqueta "$ETQ" --salida "$OUT"
$ADB pull "$V/gc-heap.log" "$OUT\\gc-$ETQ.log" >/dev/null 2>&1
log "fin"
