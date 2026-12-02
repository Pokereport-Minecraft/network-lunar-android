# Lunar Performance Engine · Etapa A (auditoría) · 02-12-2026

Rama base: `network-lunar` @ 9e35250 (Zalith 2.8.2 + 6 commits propios, publicada en GitHub). Launcher instalado en el teléfono de pruebas: 1.0.4 (104).

## Dispositivo físico de referencia

vivo V2249 · MediaTek MT6769V/CZ (Helio G85, 8 núcleos, máx. 2,0 GHz) · Mali-G52 MC2 (GLES 3.2, driver r32p1) · MemTotal 5.726 MiB, 1.806 MiB disponibles en reposo · Android 15 (API 35) · 1080×2388 a 60 Hz · ARM64.

Por RAM sería «Equilibrado»; por GPU es Ultra Lite. Es el caso que demuestra que clasificar solo por RAM es un error.

## Medido (sesión del 28-11, registros extraídos del teléfono)

| Hecho | Valor | Fuente |
|---|---|---|
| Mods cargados | 265 | latest.log:3 |
| Arranque hasta el menú | 339,08 s | latest.log:1270 |
| Heap | 2560 MB (`findBestRAMAllocation`, 5000–7168 MB) | latest.log:480 |
| Renderizador | MobileGlues, runtime Internal-21, LWJGL 3.3.3 | launcher-last.log |
| Recarga de REI al entrar al servidor | 49,03 s, 749 errores de ítems inválidos | latest.log:~2232 |
| WaterMedia/FFmpeg | falla al cargar nativos en el arranque | latest.log:640-652 |
| Sodium, ImmediatelyFast, EntityCulling | **ausentes** del perfil Lite | lista de mods |
| Optimización presente | FerriteCore 7.0.3, ModernFix 5.25.1, Lithium 0.15.4, Krypton 0.2.8 | lista de mods |
| Resolución por defecto | 60 % (cambio propio del commit 0d8d72f) | SettingsInitializer |

No medido todavía: FPS, tiempos de frame, PSS/RSS, GC, temperatura ni batería. Ningún perfil está certificado.

## Hallazgos priorizados

1. **Sin Sodium en móvil.** Es la palanca de FPS con más peso potencial. `pack/build_trial.py` ya genera los ensayos A/B, pero nunca se probaron en un teléfono físico.
2. **Arranque de 5,6 min.** Hay candidatos medibles: REI (49 s de recarga más 749 errores por mods de almacenamiento), el intento fallido de FFmpeg de WaterMedia y los registros vacíos de vanillabackport.
3. **Base Zalith desfasada.** El `main` de GitHub tiene correcciones posteriores a 2.8.2, entre ellas `fix/cve-2026-114938` (25-11). Hay que evaluar el rebase de `network-lunar`.
4. **El heap solo depende de la RAM total.** Falta medir el PSS real del proceso `:game` antes de fijar presupuestos por perfil.
5. Mod con petición externa fallida a `vsbmeza3.com` («supporter list»). Falta identificar qué mod es y auditarlo.

## Primer incremento (este cambio)

`online.pokereport.lunar.perf`, en modo observación (no cambia ningún ajuste):

- `PerformanceTier`: perfil = mínimo de RAM, CPU y GPU, con indicación de qué lo limita. Las GPU desconocidas se tratan con prudencia y los equipos de 32 bits quedan como no compatibles.
- `DeviceProbe`: lee el GL_RENDERER real con un contexto EGL de 1×1 (en caché por fingerprint), la frecuencia de la CPU desde sysfs y el estado térmico.
- `ExitClassifier`: distingue el último cierre del proceso `:game` mediante `ApplicationExitInfo` (falta de memoria/LMK, gráfico, nativo, Java, ANR o sistema) y muestra un mensaje concreto en `LunarHome`.

Pruebas: `PerformanceTierTest`, con 10/10 correctas compiladas con Kotlin 2.3.20 contra un sustituto de JUnit. Pendiente: compilar el APK en la CI y probar en el V2249.

## Evidencias (SHA-256, en `PokeReport-Devkit/reports/lunar-android-etapaA/phone`)

```
798458aac4bc3c5eab0684f70fa1c019d6e2335fb45bf3acd445586b4e697e7c  latest.log
a254b527b21e71ec7af903ff4233705900670c55865cd2cb74e33b0a44dbbe4a  launcher-last.log
d20a51186ec5575a998998b5138549d795baeb3d5c2f88fb14b21f6943db68f1  2026-11-28-2.log.gz
3f0f34c7d7c2a89b8b0e4a40faa619260f95f029f0dd725e5b3d6f0935b1ea0e  options.txt
```

## Instalación limpia observada (02-12, V2249, Wi-Fi, build de pruebas c63c1d2)

| Paso | Hora | Nota |
|---|---|---|
| JUGAR en LunarHome | 15:16:35 | Muestra «Ultra Lite · limita la gráfica · Mali-G52 MC2» |
| Bienvenida de Zalith con acuerdo de usuario | — | En inglés; requiere aceptación manual del jugador |
| Extracción de componentes (Java 21, JNA…) | — | Botón manual «Instalar» |
| Nombre de la versión | 15:18:34 | Diálogo manual |
| Mods: 128 archivos, 522 MB | ~15 s | 36 MB/s |
| Vanilla 1.21.1: 3955 archivos, 872 MB | ~90 s | 18 MB/s |
| «Moviendo archivos del modpack» | ~115 s, fin 15:22:15 | Copia archivo a archivo |
| Tutorial guiado y cuenta Offline | — | Cinco pantallas más antes de Jugar |

Fallo corregido en esta rama: `copyDirectoryContents` copiaba uno a uno y **tragaba los errores de copia**, de modo que una instalación incompleta se daba por buena. Los tres instaladores de modpack usan ahora `moveDirectoryContents`, que renombra cuando es posible y aborta si falta o difiere un archivo. Está pendiente compilarlo en la CI y medirlo.

Fricción para la etapa B: entre JUGAR y la partida hay seis interacciones manuales que un jugador nuevo no debería ver (acuerdo, extracción, nombre, tutorial, tipo de cuenta, segundo Jugar). El acuerdo se mantiene, pero debe presentarse en español y dentro del flujo de PokeReport.

## Línea base y A/B de heap (02-12, V2249, staging 0.4.88 sintético, punto de aparición, 5 min)

Metodología: `tools/lunar-perf/medir.py` (SurfaceFlinger `--latency` de la capa de VMActivity cada 2 s; meminfo y estado térmico cada 30 s). Mismo mundo, misma posición, ajustes del pack Lite (4 chunks, 30 FPS, MobileGlues, 60 %), sin tocar el teléfono.

| | Heap 2560 MB (base) | Heap 1792 MB |
|---|---|---|
| Arranque | 321,7 s (375,7 s en frío) | 326,5 s |
| FPS medio / mediana | **9,32 / 9,98** | 3,46 / 4,99 |
| 1 % / 0,1 % low | 1,05 / 0,60 | 0,64 / 0,54 |
| Fotograma p50 / p95 / p99 | 100 / 267 / 601 ms | 200 / 785 / 1319 ms |
| PSS del proceso | 4,19–4,22 GB | 3,25–3,27 GB |
| Estado térmico | 0 (37,8–38,2 °C) | 0 (37,8–38,2 °C) |

- **Conjunto vivo del heap: ~1,6 GB** después de cada GC (`-Xlog:gc`). Con 1792 MB, G1 vive en marcado concurrente con *remark* de hasta 851 ms. Bajar el heap empeora.
- Sistema durante la base: 74 MB libres, `MemAvailable` 450 MB y 5,0 de 6 GB de swap zram usados. El kernel consume un 147 % de CPU de sistema. Por hilos: render 85 %, C2 73 %, driver Mali 50 %, y tres mezcladores de OpenAL.
- Conclusión: en este teléfono el límite es el **tamaño del contenido cargado** (265 mods y 37 resource packs) más el gasto nativo, no la configuración de la JVM. La temperatura no influye. Las siguientes palancas son reducir el conjunto vivo (REI, resource packs cosméticos, mods solo de escritorio) y medir Sodium.
- El staging del móvil estaba en Cobblemon 1.8.1. Con el cliente 0.4.88 (Cobblemon 1.8.4) el `DataTracker` fallaba (índice 56 de 47) y desconectaba. Se actualizaron sus JAR a los de la réplica 0.4.88, con copia de los anteriores en `mods-0475-20261202`.

## A-B-A de REI y reproducibilidad (16:20–17:00)

| Ensayo | FPS medio | Mediana | p95 | Arranque |
|---|---|---|---|---|
| Base 1 con REI (medida unos 18 min después de lanzar) | 9,32 | 9,98 | 267 ms | 321,7 s |
| Sin REI ni LumyREI (unos 8 min después de lanzar) | 3,14 | 3,52 | 718 ms | 359,7 s |
| Base 2 con REI (unos 9 min después de lanzar) | 2,92 | 3,99 | 1035 ms | 389,6 s |
| Base 2 seguida, 10 min más, por minuto | 3,9–8,6 | — | 217–651 ms | — |

- Quitar REI **no produce una diferencia medible** ni en FPS ni en arranque (los arranques varían ±35 s con el mismo pack).
- La base 1 no se reproduce. Los FPS por minuto oscilan sin tendencia clara mientras el kernel consume hasta un 289 % de CPU de sistema con 4,8 GB de swap. En este teléfono domina la **paginación zram**: mientras el proceso ocupe unos 4 GB, ningún ajuste fino será medible.
- Desglose de `dumpsys meminfo -d` del proceso `:game` (`mediciones/meminfo-detalle-conREI.txt`):
  - Memoria anónima de la JVM: unos 3,05 GB (808 MB residentes y 2,25 GB en swap). G1 compromete los 2560 MB con un conjunto vivo de ~1,6 GB.
  - Heap nativo: 780 MB asignados (108 MB residentes y 573 MB en swap).
  - GL + EGL: 365 MB.
- `tools/lunar-perf/sesion.sh` automatiza el recorrido: lanzar, entrar al staging por teclado comprobando el destino 127.0.0.1:25639, iniciar sesión y medir. Si el destino no es el esperado, cierra el juego.

## Siguiente (revisado)

1. Build de pruebas `profileable` (solo en el canal de pruebas) para atribuir el heap nativo con Perfetto heapprofd y la CPU con simpleperf (MobileGlues, Cobblemon o audio).
2. A/B de que G1 devuelva la memoria sobrante (`MaxHeapFreeRatio`, `G1PeriodicGCInterval`), manteniendo Xmx 2560, con calentamiento fijo de 15 min y reinicio del teléfono entre ensayos.
3. Reducir el conjunto vivo: resource packs cosméticos y mods de escritorio, siempre con A/B.
4. Sodium, ImmediatelyFast y EntityCulling.

1. CI de este cambio e instalación en el V2249.
2. Línea base reproducible contra el staging local (adb reverse, cuenta sintética): FPS y frametimes con SurfaceFlinger, PSS de `:game`, temperatura y 15 min de duración.
3. A/B en el mismo teléfono: Sodium, ImmediatelyFast, EntityCulling, por separado y combinados.
4. Arranque: REI y WaterMedia en móvil, sin perder funciones de juego.
5. Rebase sobre el Zalith actual (CVE).
