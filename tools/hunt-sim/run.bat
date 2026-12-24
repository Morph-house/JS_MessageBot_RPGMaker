@echo off
rem Hunt balance simulator launcher
rem No arguments: open GUI. Arguments (key=value ...): run in console.

cd /d "%~dp0"

set "JAVA_EXE="
where java >nul 2>nul
if %errorlevel%==0 set "JAVA_EXE=java"

if not defined JAVA_EXE (
    if exist "C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot\bin\java.exe" (
        set "JAVA_EXE=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot\bin\java.exe"
    )
)

if not defined JAVA_EXE (
    echo [ERROR] Java was not found. Install JDK 11 or newer, or add java to PATH.
    pause
    exit /b 1
)

if "%~1"=="" (
    start "" "%JAVA_EXE%" HuntSim.java
    exit /b 0
)

"%JAVA_EXE%" -Dstdout.encoding=UTF-8 HuntSim.java %*
echo.
pause
