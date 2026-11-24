@echo off
rem Sets a fully project-local toolchain for cmd.exe. Usage:
rem   scripts\env.cmd
rem   cargo test --workspace
rem   cd android && gradlew.bat :app:assembleDebug -Payu.buildRust=true

set "REPO_ROOT=%~dp0.."
set "JAVA_HOME=%REPO_ROOT%\.tools\jdk17"
set "ANDROID_HOME=%REPO_ROOT%\.tools\android-sdk"
set "ANDROID_SDK_ROOT=%ANDROID_HOME%"
set "GRADLE_USER_HOME=%REPO_ROOT%\.gradle-home"
set "CARGO_HOME=%REPO_ROOT%\.tools\cargo"
set "RUSTUP_HOME=%REPO_ROOT%\.tools\rustup"
set "CARGO_TARGET_DIR=%REPO_ROOT%\target"
set "PATH=%CARGO_HOME%\bin;%JAVA_HOME%\bin;%REPO_ROOT%\.tools\mingw64\bin;%PATH%"

for /d %%D in ("%ANDROID_HOME%\ndk\*") do set "ANDROID_NDK_HOME=%%~fD"

echo AyuRust env: JDK=%JAVA_HOME%
echo AyuRust env: SDK=%ANDROID_HOME%
echo AyuRust env: NDK=%ANDROID_NDK_HOME%
