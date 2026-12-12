@echo off
setlocal
set "ADB=%~dp0.sdk\platform-tools\adb.exe"
set "SCRCPY=%~dp0.toolchain\scrcpy\scrcpy-win64-v5.0.1\scrcpy.exe"
if not exist "%ADB%" (
    echo Android Platform Tools could not be found in this workspace.
    pause
    exit /b 1
)
if not exist "%SCRCPY%" (
    echo The Daymark preview tool could not be found in this workspace.
    pause
    exit /b 1
)
"%SCRCPY%" --select-usb --no-audio --no-control --max-size=960 --window-title="Daymark Live Preview"
