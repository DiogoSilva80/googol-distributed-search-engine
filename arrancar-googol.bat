@echo off
setlocal
rem ===================================================================
rem  Googol (meta 1 + meta 2) numa so maquina, cada programa na sua janela.
rem  Duplo clique neste ficheiro. Para parar: fechar as janelas "Googol - ...".
rem ===================================================================
cd /d "%~dp0"
if not exist "googol.properties" (
  echo Erro: nao encontrei o googol.properties ao lado deste ficheiro.
  pause
  exit /b 1
)

where javac >nul 2>nul
if errorlevel 1 (
  echo Erro: o javac nao foi encontrado. Instala um JDK 17 ou superior.
  pause
  exit /b 1
)

echo [1/4] A compilar a meta 1...
powershell -NoProfile -Command "javac -encoding UTF-8 -d out -cp lib\jsoup-1.23.2.jar (Get-ChildItem src -Recurse -Filter *.java).FullName; exit $LASTEXITCODE"
if errorlevel 1 (
  echo Erro na compilacao da meta 1.
  pause
  exit /b 1
)

rem O Maven precisa do JAVA_HOME: se nao estiver definido, usa o JDK do java que esta no PATH
if not defined JAVA_HOME (
  for /f "tokens=2 delims==" %%h in ('java -XshowSettings:properties -version 2^>^&1 ^| findstr /c:"java.home"') do set "JAVA_HOME=%%h"
)
for /f "tokens=* delims= " %%a in ("%JAVA_HOME%") do set "JAVA_HOME=%%a"
echo JAVA_HOME = %JAVA_HOME%

echo [2/4] Servidor web...
if not exist "web\target\googol-web-2.0.jar" (
  echo A compilar o servidor web com o Maven. Da primeira vez demora alguns minutos e precisa de Internet...
  pushd web
  call mvnw.cmd -B package -DskipTests
  if errorlevel 1 (
    popd
    echo Erro ao compilar o servidor web.
    pause
    exit /b 1
  )
  popd
)

echo [3/4] A arrancar os programas, cada um na sua janela...
set "CP=out;lib\jsoup-1.23.2.jar"
start "Googol - Gateway" cmd /k java -cp "%CP%" gateway.Gateway
timeout /t 2 /nobreak >nul
start "Googol - Barrel1" cmd /k java -cp "%CP%" barrel.Barrel Barrel1
start "Googol - Barrel2" cmd /k java -cp "%CP%" barrel.Barrel Barrel2
start "Googol - URLQueue" cmd /k java -cp "%CP%" queue.URLQueue
timeout /t 2 /nobreak >nul
start "Googol - Downloader" cmd /k java -cp "%CP%" downloader.Downloader
start "Googol - Cliente" cmd /k java -cp "%CP%" client.Client
start "Googol - Servidor web" /d web cmd /k java -jar target\googol-web-2.0.jar

echo [4/4] A abrir o browser dentro de 15 segundos...
timeout /t 15 /nobreak >nul
start "" http://localhost:8080

echo.
echo Tudo arrancado. Para parar, fecha as janelas "Googol - ...".
echo Para recomecar do zero: fecha tudo e apaga a pasta data
echo.
pause
