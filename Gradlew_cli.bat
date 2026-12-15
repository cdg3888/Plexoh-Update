@echo off
setlocal enabledelayedexpansion
title Plexoh Dev CLI - Gradle & ADB Ultimate Manager
color 0B

:: Ir automaticamente a la carpeta raiz donde esta este script
cd /d "%~dp0"

:: Configuracion de rutas y paquete de Plexoh
set APK_DEBUG=app\build\outputs\apk\debug\app-debug.apk
set APK_RELEASE=app\build\outputs\apk\release\app-release-unsigned.apk
set PKG_NAME=com.cdgapp.plexoh
set LOG_DIR=logs_diagnostico

if not exist "%LOG_DIR%" mkdir "%LOG_DIR%"

:MENU
cls
echo ============================================================================
echo              PLEXOH DEV CLI - GRADLE ^& ADB ULTIMATE MANAGER
echo ============================================================================
echo  Proyecto: %CD%
echo ============================================================================
echo.
echo  [ 1. COMPILACION (GRADLEW) ]
echo   1. Compilar Debug (Normal / Online)
echo   2. Compilar Debug (OFFLINE - sin internet, mas rapido)
echo   3. Compilar Debug (POCA RAM - Max 1.5GB + --no-daemon)
echo   4. Compilar Release APK (assembleRelease)
echo   5. Limpiar Proyecto (clean) + Detener Daemons (--stop)
echo.
echo  [ 2. AUDITORIA DE CODIGO, PLUGINS Y OBSOLETOS ]
echo   6. Errores de codigo Kotlin + Advertencias Deprecated (Compilador)
echo   7. Android Lint (Errores API, rendimiento y recursos sin usar)
echo   8. Ktlint Check (Estilo e imports)  ^|  [8F] Formatear codigo auto
echo   9. Detekt (Funciones vacias, complejidad y malos olores - si instalado)
echo  10. Gradle Doctor (Salud de compilacion y cache - com.osacky.doctor)
echo  11. Dependency Analysis (buildHealth - librerias sin usar o mal puestas)
echo  12. Buscar actualizaciones de librerias (dependencyUpdates)
echo  13. Actualizar catalogo de versiones auto (versionCatalogUpdate)
echo  14. Tests Unitarios + Cobertura Kover (testDebugUnitTest + kover)
echo  15. Ejecutar CHECK completo (Todas las verificaciones juntas)
echo  16. Listar TODAS las tareas de verificacion disponibles en tu Gradle
echo.
echo  [ 3. DISPOSITIVO ANDROID (ADB USB, WI-FI, APK Y LOGS) ]
echo  17. Ver dispositivos conectados (adb devices -l)
echo  18. Activar ADB Wi-Fi (Conecta USB primero - detecta IP automatico)
echo  19. Instalar app-debug.apk en el celular (adb install -r -t)
echo  20. Compilar Debug + Instalar + Abrir Plexoh automaticamente
echo  21. Ver Logs en vivo de Plexoh (Logcat filtrado por app/yt-dlp)
echo  22. Guardar Logcat de errores en archivo .txt (para analisis)
echo  23. Desconectar ADB Wi-Fi / Volver a modo USB
echo.
echo  [ 4. UTILIDADES DE SEGURIDAD ]
echo  24. Crear copia de respaldo limpia del proyecto (sin build ni .gradle)
echo.
echo   0. Salir
echo ============================================================================
set /p OPCION="Selecciona una opcion: "

if "%OPCION%"=="1" goto BUILD_NORMAL
if "%OPCION%"=="2" goto BUILD_OFFLINE
if "%OPCION%"=="3" goto BUILD_LOW_RAM
if "%OPCION%"=="4" goto BUILD_RELEASE
if "%OPCION%"=="5" goto CLEAN_ALL
if "%OPCION%"=="6" goto CHECK_KOTLIN
if "%OPCION%"=="7" goto RUN_LINT
if "%OPCION%"=="8" goto RUN_KTLINT
if /i "%OPCION%"=="8F" goto FORMAT_KTLINT
if "%OPCION%"=="9" goto RUN_DETEKT
if "%OPCION%"=="10" goto RUN_DOCTOR
if "%OPCION%"=="11" goto RUN_HEALTH
if "%OPCION%"=="12" goto DEP_UPDATES
if "%OPCION%"=="13" goto CATALOG_UPDATE
if "%OPCION%"=="14" goto RUN_TESTS
if "%OPCION%"=="15" goto RUN_CHECK_ALL
if "%OPCION%"=="16" goto LIST_TASKS
if "%OPCION%"=="17" goto ADB_DEVICES
if "%OPCION%"=="18" goto ADB_WIFI
if "%OPCION%"=="19" goto ADB_INSTALL
if "%OPCION%"=="20" goto BUILD_AND_RUN
if "%OPCION%"=="21" goto ADB_LOGCAT
if "%OPCION%"=="22" goto ADB_LOG_FILE
if "%OPCION%"=="23" goto ADB_USB
if "%OPCION%"=="24" goto BACKUP_PROJECT
if "%OPCION%"=="0" exit /b

echo Opcion no valida.
timeout /t 2 >nul
goto MENU

:: ============================================================================
:: BLOQUE 1: COMPILACION
:: ============================================================================
:BUILD_NORMAL
cls
echo [+] Compilando app-debug (Modo Normal Online)...
call gradlew.bat assembleDebug --stacktrace
pause
goto MENU

:BUILD_OFFLINE
cls
echo [+] Compilando app-debug (Modo OFFLINE)...
call gradlew.bat assembleDebug --offline --stacktrace
pause
goto MENU

:BUILD_LOW_RAM
cls
echo [+] Compilando con limite estricto de RAM (1536m), max 2 workers y sin Daemon...
set GRADLE_OPTS=-Xmx1536m -XX:MaxMetaspaceSize=512m -XX:+HeapDumpOnOutOfMemoryError
call gradlew.bat assembleDebug --no-daemon --max-workers=2 -Dorg.gradle.jvmargs="-Xmx1536m -XX:MaxMetaspaceSize=512m" --stacktrace
pause
goto MENU

:BUILD_RELEASE
cls
echo [+] Compilando app-release...
call gradlew.bat assembleRelease --stacktrace
pause
goto MENU

:CLEAN_ALL
cls
echo [+] Deteniendo daemons de Gradle en segundo plano...
call gradlew.bat --stop
echo [+] Limpiando carpeta build...
call gradlew.bat clean
pause
goto MENU

:: ============================================================================
:: BLOQUE 2: AUDITORIA DE CODIGO, PLUGINS Y OBSOLETOS
:: ============================================================================
:CHECK_KOTLIN
cls
echo [+] Revisando errores de compilacion en Kotlin y codigo obsoleto (deprecated)...
echo [i] Guardando salida tambien en %LOG_DIR%\kotlin_warnings.txt
call gradlew.bat compileDebugKotlin --rerun-tasks --warning-mode all > "%LOG_DIR%\kotlin_warnings.txt" 2>&1
type "%LOG_DIR%\kotlin_warnings.txt"
echo.
echo [OK] Reporte guardado en: %LOG_DIR%\kotlin_warnings.txt
pause
goto MENU

:RUN_LINT
cls
echo [+] Ejecutando Android Lint (APIs, rendimiento, recursos muertos)...
call gradlew.bat lintDebug
echo.
echo [i] Reporte HTML generado en: app\build\reports\lint-results-debug.html
pause
goto MENU

:RUN_KTLINT
cls
echo [+] Ejecutando Ktlint Check (Formato e imports sin usar)...
call gradlew.bat ktlintCheck
pause
goto MENU

:FORMAT_KTLINT
cls
echo [+] Formateando codigo automaticamente con Ktlint...
call gradlew.bat ktlintFormat
pause
goto MENU

:RUN_DETEKT
cls
echo [+] Ejecutando Detekt (Funciones vacias, complejidad, codigo muerto)...
call gradlew.bat detekt
echo.
echo [i] Si Detekt esta instalado, revisa: app\build\reports\detekt\detekt.html
pause
goto MENU

:RUN_DOCTOR
cls
echo [+] Ejecutando diagnostico con Gradle Doctor...
call gradlew.bat help --info | findstr /i "doctor"
call gradlew.bat assembleDebug --dry-run
pause
goto MENU

:RUN_HEALTH
cls
echo [+] Analizando dependencias sin usar o mal declaradas (buildHealth)...
call gradlew.bat buildHealth
pause
goto MENU

:DEP_UPDATES
cls
echo [+] Buscando actualizaciones estables de librerias y plugins (Ben Manes)...
call gradlew.bat dependencyUpdates -Drevision=release
echo.
echo [i] Revisa el reporte completo en: build\dependencyUpdates\report.txt
if exist "build\dependencyUpdates\report.txt" (
    echo --- Resumen de actualizaciones disponibles ---
    type "build\dependencyUpdates\report.txt"
)
pause
goto MENU

:CATALOG_UPDATE
cls
echo [!] ADVERTENCIA: Esto modificara gradle\libs.versions.toml automaticamente.
echo [!] Asegurate de tener un respaldo previo (Opcion 24).
set /p CONFIRMAR="Escribe SI para continuar: "
if /i not "%CONFIRMAR%"=="SI" goto MENU
echo [+] Actualizando catalogo de versiones...
call gradlew.bat versionCatalogUpdate
pause
goto MENU

:RUN_TESTS
cls
echo [+] Ejecutando pruebas unitarias (Robolectric/JUnit) + Cobertura Kover...
call gradlew.bat testDebugUnitTest koverHtmlReportDebug
echo.
echo [i] Reporte visual Kover en: app\build\reports\kover\htmlDebug\index.html
pause
goto MENU

:RUN_CHECK_ALL
cls
echo [+] Ejecutando CHECK completo (Lint + Ktlint + Tests + Verificaciones)...
call gradlew.bat check --continue
pause
goto MENU

:LIST_TASKS
cls
echo [+] Listando todas las tareas de verificacion y ayuda de tus plugins...
call gradlew.bat tasks --group="verification"
call gradlew.bat tasks --group="help"
pause
goto MENU

:: ============================================================================
:: BLOQUE 3: DISPOSITIVO ANDROID (ADB USB, WI-FI, APK Y LOGS)
:: ============================================================================
:ADB_DEVICES
cls
echo [+] Dispositivos ADB detectados:
echo.
adb devices -l
echo.
pause
goto MENU

:ADB_WIFI
cls
echo [+] Asegurate de tener el celular conectado por cable USB ahora mismo.
pause
echo [+] Reiniciando ADB en modo TCP/IP puerto 5555...
adb tcpip 5555
timeout /t 2 >nul

echo [+] Obteniendo direccion IP Wi-Fi del telefono...
set DEVICE_IP=
for /f "tokens=9" %%a in ('adb shell ip route ^| findstr "wlan0"') do (
    set DEVICE_IP=%%a
)

if "%DEVICE_IP%"=="" (
    echo [!] No se pudo detectar la IP automaticamente.
    set /p DEVICE_IP="Escribe la IP Wi-Fi del celular (ej. 192.168.1.50): "
)

echo [+] Conectando a %DEVICE_IP%:5555...
adb connect %DEVICE_IP%:5555
echo.
echo [OK] Si dice 'connected to %DEVICE_IP%:5555', ya puedes desconectar el cable USB.
adb devices
pause
goto MENU

:ADB_INSTALL
cls
if not exist "%APK_DEBUG%" (
    echo [!] No existe %APK_DEBUG%. Compila primero con la opcion 1, 2 o 3.
    pause
    goto MENU
)
echo [+] Instalando %APK_DEBUG% en el dispositivo...
adb install -r -t "%APK_DEBUG%"
pause
goto MENU

:BUILD_AND_RUN
cls
echo [+] 1/3 Compilando APK Debug...
call gradlew.bat assembleDebug
if %errorlevel% neq 0 (
    echo [!] Fallo la compilacion. Abortando instalacion.
    pause
    goto MENU
)
echo [+] 2/3 Instalando APK en dispositivo...
adb install -r -t "%APK_DEBUG%"
if %errorlevel% neq 0 (
    echo [!] Fallo la instalacion ADB. Verifica que el celular este conectado.
    pause
    goto MENU
)
echo [+] 3/3 Iniciando Plexoh en el dispositivo...
adb shell monkey -p %PKG_NAME% -c android.intent.category.LAUNCHER 1 >nul 2>&1
echo [OK] Aplicacion abierta.
pause
goto MENU

:ADB_LOGCAT
cls
echo [+] Mostrando logs en tiempo real de %PKG_NAME% (Presiona Ctrl+C para salir)...
echo.
set APP_PID=
for /f "tokens=*" %%i in ('adb shell pidof -s %PKG_NAME% 2^>nul') do set APP_PID=%%i
if "%APP_PID%"=="" (
    echo [!] La app no esta abierta o no se detecto PID. Mostrando errores de Plexoh, yt-dlp y crashes...
    adb logcat *:E | findstr /i "plexoh youtubedl AndroidRuntime FATAL"
) else (
    echo [i] Conectado al proceso PID: %APP_PID%
    adb logcat --pid=%APP_PID%
)
pause
goto MENU

:ADB_LOG_FILE
cls
set TIMESTAMP=%date:~-4,4%%date:~-7,2%%date:~-10,2%_%time:~0,2%%time:~3,2%
set TIMESTAMP=%TIMESTAMP: =0%
set LOG_OUT=%LOG_DIR%\logcat_plexoh_%TIMESTAMP%.txt
echo [+] Capturando volcados de errores actuales de ADB en %LOG_OUT%...
adb logcat -d *:W | findstr /i "plexoh youtubedl AndroidRuntime Exception Error" > "%LOG_OUT%"
echo [OK] Archivo guardado en: %LOG_OUT%
pause
goto MENU

:ADB_USB
cls
echo [+] Desconectando sesiones Wi-Fi y volviendo a modo USB...
adb disconnect
adb usb
pause
goto MENU

:: ============================================================================
:: BLOQUE 4: UTILIDADES DE SEGURIDAD
:: ============================================================================
:BACKUP_PROJECT
cls
set TIMESTAMP=%date:~-4,4%%date:~-7,2%%date:~-10,2%_%time:~0,2%%time:~3,2%
set TIMESTAMP=%TIMESTAMP: =0%
set BACKUP_DEST=..\Plexoh_Backup_%TIMESTAMP%
echo [+] Creando copia limpia en: %BACKUP_DEST%
echo [i] Excluyendo carpetas pesadas (build, .gradle, .cxx, .git)...
robocopy "%CD%" "%BACKUP_DEST%" /E /XD build .gradle .cxx .git logs_diagnostico /NFL /NDL /NJH /NJS
echo.
echo [OK] Respaldo completado en %BACKUP_DEST%
pause
goto MENU
