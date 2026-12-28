@echo off
setlocal
rem Finds a full Java (JDK) 22 or newer, then builds once and starts the aquarium.
set "JDK="
if defined JAVA_HOME call :try "%JAVA_HOME%"
for /d %%D in ("%USERPROFILE%\.jdks\*" "%ProgramFiles%\Java\jdk*" "%ProgramFiles%\Eclipse Adoptium\jdk*") do if not defined JDK call :try "%%~D"
if not defined JDK echo Aquarium needs a JDK, version 22 or newer. Set JAVA_HOME to one. & exit /b 1
if not exist "%~dp0out\aquarium\Main.class" call :build || exit /b 1
"%JDK%\bin\java" --enable-native-access=ALL-UNNAMED -cp "%~dp0out" aquarium.Main %*
exit /b %errorlevel%

:build
pushd "%~dp0"
"%JDK%\bin\javac" --release 22 -d out src\aquarium\*.java demo\*.java
set "RC=%errorlevel%"
popd
exit /b %RC%

:try
if not exist "%~1\bin\javac.exe" exit /b
if not exist "%~1\release" exit /b
for /f "tokens=2 delims==." %%V in ('findstr /b "JAVA_VERSION=" "%~1\release"') do set "V=%%~V"
set "V=%V:"=%"
if %V% GEQ 22 set "JDK=%~1"
exit /b
