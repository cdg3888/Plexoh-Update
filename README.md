# Plexoh (V18)

**Plexoh** es una aplicación Android multimedia escrita en **Kotlin** y **Jetpack Compose (Material 3)** con arquitectura **MVVM + Clean Architecture** e inyección de dependencias con **Hilt**. Integra un navegador web con escudo bloqueador multinivel y DNS privado (DoH), interceptor pasivo de medios (*Media Sniffer*), extracción dual (**NewPipeExtractor** + **yt-dlp / FFmpeg**), motor de descargas multihilo (**TurboHttpDownloader** + WorkManager), **YouTube Hub / Shorts**, **Music Hub Hi-Res** con ecualizador, estrategia híbrida de reproducción (**Media3 ExoPlayer** + **LibVLC**), biblioteca persistente en **Room v8**, respaldo local JSON y transmisión a TV (**Chromecast / DLNA**).

---

## Estado actual de la aplicación (V18)

- **Identificador de paquete:** `com.cdgapp.plexoh` (`namespace` y `applicationId`)
- **Versión en Gradle:** `versionCode = 1`, `versionName` por defecto `1.0.0` (en CI de Release: `1.0.<run_number>`)
- **SDK y ABI:** `minSdk = 24`, `compileSdk = 35`, `targetSdk = 35`, empaquetado actual mediante `splits.abi` exclusivamente para **`arm64-v8a`** (`isUniversalApk = false`).
- **Implementaciones reales en DI (`EngineModule`):** Todos los motores principales (`CompositeMediaExtractorEngine`, `YoutubeDLMediaEngine`, `RealShieldFilterProvider`, `RealStreamSnifferEngine`, `GoogleDlnaScreencastProvider`, `RoomLibraryRepository`) están cableados a implementaciones reales; `data/stub/` únicamente conserva `StubScreencastProvider.kt` como respaldo histórico no enlazado.

---

## Funcionalidades activas por módulo

### 1. Navegador integrado, Escudo (*Shield*), Cookies e Incógnito
- **Navegador multipestaña (`BrowserScreen`, `BrowserViewModel`, `PlexohWebView`):** Pestañas persistentes en Room (`BrowserTabEntity`), modo **Incógnito** con contexto WebView aislado, conmutación de *User-Agent* (`MOBILE` / `DESKTOP`), barra de progreso y buscador configurable (`Google`, `DuckDuckGo`, `Bing`, `Brave`).
- **Plexoh Shield (`RealShieldFilterProvider`, `RuleMatcher`, `AdGuardDohResolver`):**
  - **10 módulos granulares (`ShieldModule`):** anuncios (`ADS`), popups (`POPUPS`), pestañas en segundo plano (`BACKGROUND_TABS`), redirecciones por clic (`CLICK_REDIRECTS`), anuncios al reproducir video (`VIDEO_PLAY_ADS`), blindaje estricto de red (`STRICT_NETWORK`), rastreadores (`TRACKERS`), cookies de terceros (`THIRD_PARTY_COOKIES`), anti-huella digital / WebRTC (`FINGERPRINTING`) y defensa anti-adblock (`ANTI_ADBLOCK`).
  - **Perfiles globales y reglas por sitio:** Modos `BALANCED`, `STRICT`, `OFF` y `CUSTOM`, overrides persistentes por host, excepciones persistentes de redirección y lista blanca en Room (`ShieldAllowlistEntity`).
  - **Bloqueo en red, cosmético y DNS privado:** Filtrado en `shouldInterceptRequest`, inyección de selectores CSS cosméticos y resolución RFC 8484 DNS-over-HTTPS contra `https://dns.adguard-dns.com/dns-query` (`AdGuardDohResolver`, caché TTL en memoria de hasta 1,024 dominios).
  - **Listas dinámicas (Hot-Swap):** Base offline en `assets/default_shield_rules.txt`, sincronización automática/manual con listas comunitarias (AdGuard DNS / EasyList / EasyPrivacy) e importación desde URL o archivos `.txt` / `.json`.
- **Gestión de cookies (`PlexohCookieManager`):** Importación múltiple y fusión por dominio de archivos Netscape (`cookies.txt`) o pares `nombre=valor`, detección de plataformas y advertencia ante ausencia de tokens de sesión, exportación y limpieza sincronizada con `CookieManager.flush()`.

### 2. Media Sniffer avanzado
- **Detección pasiva y de red (`RealStreamSnifferEngine`, `YouTubeWebSnifferBridge`, `StreamManifestEstimator`, `MediaOptionFactory`):**
  - Intercepta tráfico de red e inspecciona el DOM en `PlexohWebView` para capturar video directo (`MP4`, `WEBM`, `MKV`), manifiestos adaptativos **HLS (`.m3u8`)** y **DASH (`.mpd`)**, pistas de audio e **imágenes HD**.
  - Estima variantes y resoluciones leyendo manifiestos (concurrencia acotada por `Semaphore(3)`), extrae metadatos pasivos de YouTube/Shorts mediante `YouTubeWebSnifferBridge` y agrupa variantes en `SnifferResourceGroup`.
  - **UI (`SnifferScreen`, `SnifferFilterSheet`, `QualitySelectorSheet`):** Filtros persistentes por tipo de medio (`ALL`, `VIDEO`, `AUDIO`, `IMAGE`), formato de audio, calidad mínima, duración mínima, ocultado de HLS solo-audio y filtro rápido de *YouTube Shorts*; previsualización directa, selección de calidad, guardado en listas *Ver Después*, exportación (`.txt`/`.m3u8`) y envío a Cast.

### 3. Extracción, descargas Turbo, Bulk y deduplicación
- **Motores de extracción (`CompositeMediaExtractorEngine`, `NewPipeMediaEngine`, `YoutubeDLMediaEngine`):**
  - **YouTube / Shorts / Music:** Selección configurable entre `AUTO`, `NEWPIPE` y `YTDLP` (`YouTubeEnginePreference`), búsqueda paginada y expansión de playlists y canales (`SocialUrlNormalizer.isExpandableYouTubeCollectionUrl`).
  - **Redes sociales y web general:** Extracción mediante `youtubedl-android` (`0.18.1` + FFmpeg, canal `NIGHTLY`) con soporte de subtítulos (`.srt`/`.vtt`), carátula y etiquetas ID3 (`embedMediaTags`), además de prioridad opcional `[vcodec^=avc1]` (`preferAvcCompatibility`).
- **Fotos y carruseles de Instagram / Facebook (`SocialImageExtractor`):** Fallback automático para extraer imágenes de alta resolución y carruseles cuando `yt-dlp` no encuentra video o ante respuestas HTTP 403/sesiones con cookies reforzadas.
- **Descarga Turbo y cola en segundo plano (`TurboHttpDownloader`, `MediaDownloadWorker`, `DownloadConcurrencyLimiter`):**
  - Descargas HTTP segmentadas en **4 a 8 hilos paralelos** (`4`, `6`, `8` seleccionables en Ajustes) cuando el servidor soporta `Accept-Ranges`, con fallback secuencial.
  - Ejecución mediante `WorkManager` respetando restricción opcional de solo Wi-Fi (`wifiOnlyDownloads`).
- **Descarga masiva y captura rápida (`BulkDownloadScreen`, `CaptureQueueScreen`, `CaptureModeService`, `CaptureQueueRepository`):**
  - Procesamiento por lotes (*Bulk* y *Smart Batch*), compartición directa desde apps externas (`ShareCaptureActivity`, `ShareDownloadActivity`), servicio en primer plano con notificación fija (`CaptureModeService`) y captura en 1 toque desde portapapeles (`ClipboardCaptureTrampolineActivity`).
- **Deduplicación canónica (`SocialUrlNormalizer`):** Eliminación de parámetros de seguimiento, resolución de enlaces cortos (`fb.watch`, `/share/`, `vm.tiktok.com`, etc.) y generación de `canonicalMediaKey` (`yt:`, `ig:`, `tt:`, `fb:`) indexado en Room (`download_items` y `captured_links`).

### 4. YouTube Hub, Shorts y Music Hub
- **YouTube Hub & Shorts (`ShortsScreen`, `ShortsViewModel`, `YouTubeHubPlaybackManager`, `YouTubeHubPlaybackService`, `SponsorBlockRepository`):**
  - Reproductor vertical con swipe para Shorts, pestañas Explorar / Shorts / Historial, categorías y sugerencias configurables (máx. 20), canales seguidos (máx. 40), auto-avance configurable, selector de pista de audio/doblaje, velocidad, calidad, integración **SponsorBlock**, persistencia de historial y posición (`YouTubeHistoryEntity`) y reproducción en segundo plano.
- **Plexoh Music Hub (`MusicHubSheet`, `FullMusicPlayerSheet`, `MusicMiniPlayerBar`, `MusicPlaybackController`, `PlexohPlaybackService`, `PlexohAudioEffectsManager`):**
  - Tres pestañas (*Explorar*, *Tu Música* local y *Cola*), descarga directa en **FLAC**, **WAV** y **MP3** (además de OPUS/M4A/ALAC soportados en `AudioQualityFormat`), badges **HI-RES** / **LOSSLESS** con detalles técnicos (`MediaTechnicalInfoExtractor`), temporizador de apagado, velocidad de reproducción, cola reordenable y ecualizador de 5 bandas + Bass Boost + Virtualizer.

### 5. Estrategia inteligente de reproductores, PiP y exclusividad
- **Enrutamiento híbrido (`SmartPlayerStrategy`):**
  - **Archivos locales:** Se enrutan exclusivamente a **LibVLC** (`LibVlcVideoPlayerPanel`) para mayor compatibilidad de contenedores/códecs locales.
  - **Streams remotos (`http/https/rtmp/rtsp` y `.m3u8`):** Se enrutan a **Media3 ExoPlayer** (`PlexohVideoPlayerPanel`), salvo manifiestos `.mpd` / `"DASH"` que van a **LibVLC** o preferencias explícitas del usuario (`VideoPlayerEngine`).
  - **Fallback automático de códecs (`Exynos VP9/AV1`):** Si Media3 falla al decodificar o inicializar superficie, `PlexohActivityCoordinator` registra el ítem en `media3FallbackItemIds` y conmuta automáticamente a LibVLC.
- **Exclusividad y PiP (`PlaybackCoordinationBus`, `MainActivity`, `PlexohActivityCoordinator`):**
  - `PlaybackCoordinationBus` asegura un único reproductor activo a la vez entre reproductor modal, YouTube Hub y Music Hub.
  - Picture-in-Picture automático al salir de la app (`onUserLeaveHint`) cuando `enableGlobalPictureInPicture` está habilitado.

### 6. Biblioteca local, Room DB, Respaldos JSON y Cast
- **Biblioteca local (`LibraryScreen`, `RoomLibraryRepository`, `PlexohDownloadsFolderScanner`, `VideoThumbnailExtractor`, `BiometricAuthHelper`):**
  - Lista de descargas (activas, completadas, fallidas), listas *Ver Después* por colección (`WatchLaterEntity`), escáner de la carpeta `Download/Plexoh`, extracción de miniaturas locales y bloqueo biométrico/PIN opcional (`BiometricLockMode`: desactivado, solo biblioteca o app completa).
- **Base de datos Room (`PlexohDatabase`):** Esquema en **versión 8** (`exportSchema = false`) con migraciones explícitas `MIGRATION_1_2` → `MIGRATION_7_8` y 8 entidades (`download_items`, `bulk_batches`, `favorite_sites`, `watch_later_items`, `captured_links`, `browser_tabs`, `shield_allowlist`, `youtube_history`).
- **Respaldo local JSON (`PlexohBackupManager`):** Exportación e importación (`schemaVersion = 1`) de favoritos, *Ver Después*, cola de captura, configuración global del Escudo, lista blanca, reglas por página y preferencias de DataStore.
- **Transmisión a TV (`GoogleDlnaScreencastProvider`, `DlnaDeviceDiscovery`, `DlnaTransportController`, `LanMediaServer`, `LocalStreamHeaderProxy`, `CastPickerSheet`):**
  - Descubrimiento simultáneo de **Chromecast** (Google Cast SDK / `MediaRouter`) y **Smart TVs DLNA** (SSDP multicast + parsing XML UPnP).
  - Transmisión de archivos locales mediante `LanMediaServer` (servidor HTTP LAN con soporte `Range` y token aleatorio de 24 bytes) y de streams HTTP(S)/HLS con cabeceras mediante `LocalStreamHeaderProxy.forLanCast`.

### 7. Personalización y actualizaciones
- **Catálogo de temas (`Theme.kt`, `SettingsAndLibraryModels.kt`):** **26 temas** (`ThemeAccentOption`) organizados en 4 categorías (`Oscuro Clásico`, `Oscuro Vibrante`, `Futurista / Neón` y `Alto Contraste`, incluyendo 3 modos OLED puros y 1 tema claro de alto contraste).
- **Actualizador integrado (`LibraryUpdateManager`, `GitHubAppUpdateManager`):** Actualización en caliente de `yt-dlp` (canal `NIGHTLY`) y listas Shield sin reinstalar la app, más verificador e instalador de nuevas APK vía GitHub Releases API y `FileProvider`.

---

## Arquitectura y mapa real de paquetes

Raíz del código fuente: `app/src/main/java/com/cdgapp/plexoh/`

```text
com.cdgapp.plexoh/
├── PlexohApplication.kt                  # Hilt, WorkManager, Coil ImageLoader y warm-up async de Hub/caché
├── MainActivity.kt                       # FragmentActivity (BiometricPrompt), Edge-to-Edge, PiP y deep links
├── capture/
│   ├── CaptureModeService.kt             # ForegroundService con notificación fija y alertas de detección
│   ├── CaptureQueueRepository.kt         # Cola persistente, cooldown/deduplicación y análisis de enlaces
│   ├── ClipboardCaptureTrampolineActivity.kt
│   ├── ShareCaptureActivity.kt           # Share Target -> Cola de Captura
│   └── ShareDownloadActivity.kt          # Share Target -> Descarga directa
├── data/
│   ├── backup/                           # PlexohBackupManager (JSON v1)
│   ├── cast/                             # GoogleDlnaScreencastProvider, DlnaDeviceDiscovery, DlnaTransportController, LanMediaServer, PlexohCastOptionsProvider
│   ├── cookies/                          # PlexohCookieManager (Netscape parser/merge + WebView CookieManager)
│   ├── diagnostics/                      # DiagnosticLogger (buffer circular + archivo de log + crash handler)
│   ├── engines/                          # CompositeMediaExtractorEngine, LibraryUpdateManager, SocialImageExtractor, TurboHttpDownloader
│   │   ├── newpipe/                      # NewPipeMediaEngine, YouTubeMusicDetector
│   │   └── ytdlp/                        # YoutubeDLMediaEngine, YtDlpEngineInitializer
│   ├── local/                            # PlexohDatabase (v8, MIGRATION_1_2..7_8), Entities.kt (8 tablas), Daos.kt, HeaderJsonCodec
│   ├── network/                          # NetworkConnectivityChecker
│   ├── playback/                         # SmartPlayerStrategy, PlaybackCoordinationBus, PlexohMediaCache, LocalStreamHeaderProxy, MusicPlaybackController, YouTubeHubPlaybackManager, PlexohAudioEffectsManager, PlexohPlaybackService, YouTubeHubPlaybackService, SponsorBlockRepository, LibVlcVideoSupport, MediaMimeResolver, MediaTechnicalInfoExtractor, MusicPlaybackState
│   ├── preferences/                      # PlexohPreferences, YouTubeHubSettingsStore (DataStore)
│   ├── repository/                       # RoomLibraryRepository, PlexohDownloadsFolderScanner
│   ├── shield/                           # RealShieldFilterProvider, RuleMatcher, AdGuardDohResolver
│   ├── sniffer/                          # RealStreamSnifferEngine, StreamManifestEstimator, YouTubeWebSnifferBridge, MediaOptionFactory
│   ├── stub/                             # StubScreencastProvider (respaldo histórico no enlazado en DI)
│   ├── update/                           # GitHubAppUpdateManager, AppReleaseVersion
│   ├── url/                              # SocialUrlNormalizer
│   └── worker/                           # MediaDownloadWorker, DownloadConcurrencyLimiter, VideoThumbnailExtractor
├── di/
│   ├── DatabaseModule.kt                 # Room DB + migraciones 1->8 + DAOs
│   └── EngineModule.kt                   # Bindings Singleton + OkHttpClient compartido con AdGuardDohResolver
├── domain/
│   ├── contracts/                        # LibraryRepository, MediaExtractorEngine, MediaProcessorEngine, ScreencastProvider, ShieldFilterProvider, StreamSnifferEngine
│   └── model/                            # MediaModels, SettingsAndLibraryModels, ShieldAndStreamModels
├── security/
│   └── BiometricAuthHelper.kt            # BiometricPrompt (STRONG | WEAK | DEVICE_CREDENTIAL)
└── ui/
    ├── components/                       # CastPickerSheet, FullMusicPlayerSheet, MusicHubSheet, MusicMiniPlayerBar, YouTubeHubMiniBar, MediaPlayerDialog, PlexohVideoPlayerPanel, LibVlcVideoPlayerPanel, PlexohEqualizerPanel, QualitySelectorSheet, SnifferFilterSheet, StartupAndUpdateDialogs
    ├── navigation/                       # PlexohNavigation.kt (NavHost, bottom bar, bloqueo biométrico y diálogo Cast/Music global)
    ├── screens/
    │   ├── browser/                      # BrowserScreen, BrowserViewModel, PlexohWebView
    │   ├── bulk/                         # BulkDownloadScreen, BulkDownloadViewModel
    │   ├── capture/                      # CaptureQueueScreen, CaptureQueueViewModel
    │   ├── home/                         # HomeScreen, HomeViewModel
    │   ├── library/                      # LibraryScreen, LibraryComponents, LibraryViewModel
    │   ├── settings/                     # SettingsScreen, SecurityBackupSettingsSection, SettingsViewModel
    │   ├── shield/                       # ShieldAndEnginesScreen, ShieldViewModel
    │   ├── shorts/                       # ShortsScreen, ShortsViewModel, YouTubeHubDetailsSheet, YouTubeHubOptionsSheet
    │   └── sniffer/                      # SnifferScreen, SnifferViewModel
    ├── state/                            # PlexohActivityCoordinator (PiP, fallbacks Media3->LibVLC, Cast global)
    └── theme/                            # Theme.kt (PlexohTheme, 26 paletas PlexohColorPalette)
```

- **Estado de `app/src/test/`:** El directorio `app/src/test/` **no existe** actualmente en este repositorio (aunque las dependencias de testing están declaradas en `gradle/libs.versions.toml` y `app/build.gradle.kts`). Ver sección de CI y pruebas más abajo.

---

## Reglas críticas y decisiones de arquitectura

1. **Enrutamiento obligatorio Local → LibVLC / Red → Media3 (`SmartPlayerStrategy`):**
   - Los archivos locales y manifiestos DASH (`.mpd`) se reproducen con **LibVLC** para evitar fallos del decodificador hardware (especialmente VP9/AV1 en SoC Exynos).
   - Los streams remotos HTTP(S)/HLS se reproducen con **Media3 ExoPlayer** con soporte de caché (`SimpleCache`). Si Media3 falla durante la reproducción, `PlexohActivityCoordinator` añade el ID a `media3FallbackItemIds` (acotado a 100 entradas) para cambiar a LibVLC en el reintento.
2. **`AndroidView` en Compose: usar `key(...)` + `onRelease`, nunca `movableContentOf`:**
   - Para `PlayerView` (Media3), `VLCVideoLayout` (LibVLC) y `WebView` (`ShortsScreen`, `HomeScreen`, `PlexohVideoPlayerPanel`, `LibVlcVideoPlayerPanel`, `MediaPlayerDialog`, `PlexohWebView`), se debe mantener la identidad mediante `key(...)` y liberar vistas/superficies en `onRelease`. Usar `movableContentOf` con `AndroidView` provoca `IllegalStateException: AndroidViewHolder$layoutNode already has a parent`.
3. **Límites acotados en colecciones y cachés en memoria:**
   - `LocalStreamHeaderProxy`: máx. `4,096` URLs cacheadas y pool fijo de `6` hilos (`Executors.newFixedThreadPool(6)`).
   - `RealStreamSnifferEngine`: máx. `200` streams detectados y `Semaphore(3)` para inspección de manifiestos.
   - `RealShieldFilterProvider`: `evaluationCache` acotado a `512` entradas.
   - `AdGuardDohResolver`: caché DNS DoH acotado a `1,024` entradas.
   - `YouTubeHubPlaybackManager`: máx. `40` entradas SponsorBlock en memoria y `160` registros de cabeceras; `ShortsViewModel` acotado a `30` mapas cacheados; `PlexohActivityCoordinator` máx. `100` IDs de fallback.
   - `PlexohMediaCache`: `SimpleCache` configurable entre `64` y `1,024 MB` (por defecto `256 MB`, requiere reinicio para cambiar tamaño), timeouts HTTP de `10,000 ms` (conexión) y `15,000 ms` (lectura).
   - `DiagnosticLogger`: máx. `256,000` caracteres en memoria y `512,000` bytes en disco.
4. **Ejecución cancelable de metadatos `yt-dlp` y control de concurrencia:**
   - En `YoutubeDLMediaEngine`, la extracción rápida de metadatos usa `executeCancellableMetadataCommand` (`ProcessBuilder` + `suspendCancellableCoroutine`) destruyendo el proceso nativo si la corrutina se cancela.
   - `CaptureQueueRepository` aplica `META_EXTRACTION_COOLDOWN_MS = 3_800L` (+ jitter `0..700 ms`) y `Semaphore(2)` para evitar bloqueos por tasa (*rate limit*) en redes sociales.
5. **Persistencia inmediata de cookies (`flush()`):**
   - Toda mutación en `PlexohCookieManager` (`importCookies`, `clearAllCookies`, etc.) invoca `CookieManager.getInstance().flush()` para garantizar que el WebView y las descargas posteriores lean la sesión sin esperar a la escritura diferida de Android.
6. **Seguridad y recursos en Cast / DLNA:**
   - `DlnaDeviceDiscovery` usa un `WifiManager.MulticastLock` (`setReferenceCounted(false)`) liberado siempre en bloque `finally` y restringe URLs UPnP a direcciones LAN/loopback.
   - `LanMediaServer` exige que los archivos locales pertenezcan a directorios propios o `Download` públicos y autentica cada petición con un token aleatorio en la ruta URL.
7. **Exclusividad de reproductores (`PlaybackCoordinationBus`):**
   - Todo reproductor que inicie reproducción debe solicitar foco en `PlaybackCoordinationBus` para pausar/detener automáticamente los demás (por ejemplo, YouTube Hub vs Music Hub vs diálogo de vista previa).
8. **Integridad de Room (`PlexohDatabase` v8):**
   - No incrementar la versión ni alterar entidades sin añadir la correspondiente `Migration(N, N+1)` en `DatabaseModule.kt`.

---

## Requisitos, dependencias, CI/CD y pruebas

### Stack y versiones verificadas (`gradle/libs.versions.toml` y `app/build.gradle.kts`)

| Componente / Librería | Versión exacta |
| :--- | :--- |
| Android Gradle Plugin (AGP) | `8.7.2` |
| Kotlin / KSP | `2.0.21` / `2.0.21-1.0.27` |
| Java / JVM Target | `17` (`desugar_jdk_libs: 2.1.5`) — CI ejecuta con JDK `21` (Temurin) |
| Hilt / Hilt Work / Navigation Compose | `2.52` / `1.2.0` / `1.2.0` |
| Compose BOM | `2025.02.00` |
| Navigation Compose | `2.8.5` |
| Room | `2.6.1` |
| DataStore Preferences | `1.1.3` |
| WorkManager | `2.10.0` |
| Kotlinx Coroutines | `1.9.0` |
| Media3 (ExoPlayer / Session / DataSource-OkHttp) | `1.5.1` |
| LibVLC (`org.videolan.android:libvlc-all`) | `3.6.5` |
| `youtubedl-android` (`library` + `ffmpeg`) | `0.18.1` |
| NewPipeExtractor (`com.github.TeamNewPipe:NewPipeExtractor`) | `v0.27.1` |
| OkHttp / MockWebServer | `4.12.0` |
| Coil (`coil-compose`) | `2.7.0` |
| Google Cast (`play-services-cast-framework`) + MediaRouter | `21.5.0` / `1.7.0` |
| AndroidX WebKit / Biometric / Fragment | `1.12.1` / `1.1.0` / `1.8.5` |
| Herramientas de análisis en Gradle | Detekt `1.23.8`, ktlint `12.1.2`, Kover `0.9.1`, Dependency Analysis `2.19.0` |

### Workflows de GitHub Actions y secretos requeridos
- **`.github/workflows/release-apk.yml` (`Publish Android release`):**
  - Se dispara en `push` a `main` (ignorando `*.md`, `**/*.md`, `*.txt`, `docs/**`) o mediante `workflow_dispatch`.
  - Ejecuta `./gradlew testDebugUnitTest` y luego `./gradlew assembleRelease -PplexohVersionName=1.0.<run_number>`, empaquetando `Plexoh-<version>-arm64-v8a.apk` en GitHub Releases.
  - **Secretos requeridos:** `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` (y `GITHUB_TOKEN` automático para crear el Release).
- **`.github/workflows/android-ci Compilación y Pruebas.yml` (`Android CI`):**
  - Actualmente configurado únicamente con `workflow_dispatch`; ejecuta `testDebugUnitTest`, `assembleDebug`, `detekt` (`ignoreFailures = true`) y `ktlintCheck` (`ignoreFailures = true`).
- **`.github/workflows/merge-dependabot.yml` (`Auto-merge Dependabot`):**
  - Escucha `workflow_run` completados de `Android CI` para PRs de Dependabot; requiere el secreto **`DEPENDABOT_AUTOMERGE_TOKEN`**.
- **`.github/workflows/Limpieza Workflows.yml`:** Limpieza manual de historial de ejecuciones en GitHub Actions.

### Estado de la suite de pruebas (`app/src/test/`)
- Aunque `gradle/libs.versions.toml` y `app/build.gradle.kts` configuran **JUnit (`4.13.2`)**, **Robolectric (`4.14.1`)**, **`kotlinx-coroutines-test` (`1.9.0`)**, **Compose UI Test** y **MockWebServer (`4.12.0`)** (y los workflows ejecutan `./gradlew testDebugUnitTest`), **actualmente no existen archivos de prueba en `app/src/test/` dentro de este checkout**.

---

## Pendientes reales y limitaciones conocidas

1. **Suite de tests ausente en el código actual:** Es necesario añadir o restaurar los tests unitarios y Robolectric en `app/src/test/java/com/cdgapp/plexoh/` para que `testDebugUnitTest` cubra regresiones en Shield, Sniffer, `SocialUrlNormalizer`, Room migrations, `SmartPlayerStrategy` y ViewModels.
2. **Actualizador APK apunta a un repositorio anterior y declara ABI extra:** En `GitHubAppUpdateManager.kt`, `LATEST_RELEASE_URL` y `PUBLIC_RELEASES_PAGE_URL` todavía apuntan a `cdgcristiandavidgonzalez-ops/Plexoh--V12` (en lugar de `cdg3888/PLEXOH-V18`), y `SUPPORTED_ABIS` incluye `armeabi-v7a` aunque `app/build.gradle.kts` solo compila `arm64-v8a`.
3. **Disparador CI y hash de Release:** `android-ci Compilación y Pruebas.yml` no incluye evento `pull_request`, lo que impide que `merge-dependabot.yml` actúe automáticamente sobre PRs; además, `release-apk.yml` aún no genera ni adjunta un archivo `.sha256` en la Release.
4. **Desajuste menor en límite de descargas simultáneas:** `PlexohPreferences.setMaxConcurrentDownloads` y `SettingsScreen` ofrecen valores `1..3`, mientras `DownloadConcurrencyLimiter` permite hasta `1..8`.
5. **Cast de DASH con cabeceras y streams con audio separado:** `GoogleDlnaScreencastProvider` / `LocalStreamHeaderProxy.forLanCast` adaptan streams HTTP(S) y HLS `.m3u8`, pero los manifiestos DASH (`.mpd`) que exigen cabeceras de sesión y las variantes del Sniffer con `pairedAudioUrl` separado no pueden enviarse directamente a Chromecast/DLNA sin muxing previo.
6. **Validación en hardware físico:** Quedan sujetas a prueba en dispositivos físicos la reproducción completa vía Chromecast y Smart TVs DLNA variadas, la auto-actualización de APK firmada end-to-end y la re-adopción de archivos en `Download/Plexoh` tras reinstalación bajo Scoped Storage.
