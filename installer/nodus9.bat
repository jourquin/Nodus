@echo off
setlocal DisableDelayedExpansion
rem This script launches the Nodus application

rem Get the path to this script
set "HERE=%~dp0"
set "NODUS9_HOME=%HERE:~0,-1%"

if not defined NODUS9_JAVAW set "NODUS9_JAVAW=javaw.exe"
if not defined NODUS9_PROJECT_FILE set "NODUS9_PROJECT_FILE=%~1"

set "LIBDIR=%NODUS9_HOME%/lib/*;%NODUS9_HOME%/lib/groovy/*"
set "JDBCDIR=%NODUS9_HOME%/jdbcDrivers/*"
set "NODUSJAR=%NODUS9_HOME%/nodus9.jar"

rem Set classpath
set "NODUSCP=%NODUSJAR%;%LIBDIR%;%JDBCDIR%;%NODUS9_HOME%;"

rem Set default values for the JVM heap sizes if not yet set
"%NODUS9_JAVAW%" -cp "%NODUSCP%" -DNODUS_HOME="%NODUS9_HOME%" edu.uclouvain.core.nodus.utils.SetJVMArgs
call "%NODUS9_HOME%\jvmargs.bat"

start "" "%NODUS9_JAVAW%" -cp "%NODUSCP%" %JVMARGS% "--patch-module=java.desktop=%NODUS9_HOME%/lib/JPositionChooser.jar" -DNODUS_HOME="%NODUS9_HOME%" edu.uclouvain.core.nodus.Nodus "%NODUS9_PROJECT_FILE%"
