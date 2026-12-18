/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Creates platform-specific launchers for the exported project and its portable workspace. */
final class GrassProjectLauncher {
  static final String MACOS_FILE_NAME = "Open in GRASS.command";
  static final String LINUX_FILE_NAME = "Open in GRASS.sh";
  static final String WINDOWS_FILE_NAME = "Open in GRASS.bat";

  private GrassProjectLauncher() {}

  /** Writes all launchers and returns the two files that need executable Unix permissions. */
  static List<Path> write(Path project) throws IOException {
    String unixScript = """
        #!/bin/bash
        # Open the native GRASS project in this folder, including its map workspace.
        set -e
        project="$(cd -- "$(dirname -- "$0")" && pwd -P)"
        workspace="$project/workspace-portable.gxw"
        if [[ ! -f "$workspace" || ! -d "$project/PERMANENT" ]]; then
          echo "The GRASS project or workspace is missing from: $project" >&2
          exit 1
        fi
        grass="${GRASS_EXECUTABLE:-}"
        if [[ -z "$grass" && "$(uname -s)" == Darwin ]]; then
          # The GUI application's Finder launcher ignores the supplied .gxw filename.
          # Use its actual command-line entry point and bundled Python instead.
          for app in /Applications/GRASS*.app "$HOME"/Applications/GRASS*.app; do
            candidate="$app/Contents/Resources/bin/grass"
            if [[ -x "$candidate" ]]; then
              grass="$candidate"
              break
            fi
          done
        fi
        if [[ -z "$grass" ]]; then
          grass="$(command -v grass || true)"
        fi
        if [[ -z "$grass" ]]; then
          # Some Linux distributions install a versioned command, for example grass85.
          IFS=: read -r -a directories <<< "$PATH"
          for directory in "${directories[@]}"; do
            for candidate in "${directory:-.}"/grass[0-9]*; do
              if [[ -f "$candidate" && -x "$candidate" &&
                    "${candidate##*/}" =~ ^grass[0-9]+$ ]]; then
                grass="$candidate"
                break 2
              fi
            done
          done
        fi
        if [[ -z "$grass" || ! -x "$grass" ]]; then
          echo "GRASS GIS is required. Install GRASS or set GRASS_EXECUTABLE to its launcher." >&2
          exit 1
        fi
        if [[ "$grass" == *.app/Contents/Resources/bin/grass ]]; then
          gisbase="${grass%/bin/grass}"
          python="$gisbase/python.app/Contents/MacOS/python"
          if [[ -x "$python" ]]; then
            # Use the GUI-capable Python executable, as the normal macOS GRASS launcher does.
            export GRASS_PYTHON="$python"
            export GDAL_DATA="$gisbase/share/gdal"
            exec "$python" "$grass" "$project/PERMANENT" --exec g.gui -f "workspace=$workspace"
          fi
        fi
        exec "$grass" "$project/PERMANENT" --exec g.gui -f "workspace=$workspace"
        """;
    Path macos = project.resolve(MACOS_FILE_NAME);
    Path linux = project.resolve(LINUX_FILE_NAME);
    Files.writeString(macos, unixScript);
    Files.writeString(linux, unixScript);
    Files.writeString(project.resolve(WINDOWS_FILE_NAME), windowsScript());
    return List.of(macos, linux);
  }

  private static String windowsScript() {
    return """
        @echo off
        setlocal DisableDelayedExpansion
        rem Open the GRASS project beside this launcher, including the portable workspace.
        set "MAPSET=%~dp0PERMANENT"
        set "WORKSPACE=%~dp0workspace-portable.gxw"
        if not exist "%MAPSET%\\DEFAULT_WIND" goto missing_project
        if not exist "%WORKSPACE%" goto missing_project
        set "GRASS="
        if defined GRASS_EXECUTABLE (
          if exist "%GRASS_EXECUTABLE%" set "GRASS=%GRASS_EXECUTABLE%"
        )
        if not defined GRASS (
          for /f "delims=" %%G in ('where grass.bat grass.exe grass8*.bat grass8*.exe 2^>nul') do (
            if not defined GRASS set "GRASS=%%G"
          )
        )
        if not defined GRASS if defined OSGEO4W_ROOT (
          for %%G in ("%OSGEO4W_ROOT%\\bin\\grass*.bat" "%OSGEO4W_ROOT%\\bin\\grass*.exe") do (
            if not defined GRASS if exist "%%~fG" set "GRASS=%%~fG"
          )
        )
        if not defined GRASS (
          for %%D in ("%SystemDrive%\\OSGeo4W\\bin" "%SystemDrive%\\OSGeo4W64\\bin") do (
            for %%G in ("%%~fD\\grass*.bat" "%%~fD\\grass*.exe") do (
              if not defined GRASS if exist "%%~fG" set "GRASS=%%~fG"
            )
          )
        )
        if not defined GRASS (
          for /d %%D in ("%ProgramFiles%\\GRASS*" "%ProgramFiles(x86)%\\GRASS*") do (
            for %%B in ("%%~fD" "%%~fD\\bin") do (
              for %%G in ("%%~fB\\grass*.bat" "%%~fB\\grass*.exe") do (
                if not defined GRASS if exist "%%~fG" set "GRASS=%%~fG"
              )
            )
          )
        )
        if not defined GRASS goto missing_grass
        "%GRASS%" "%MAPSET%" --exec g.gui -f "workspace=%WORKSPACE%"
        if errorlevel 1 pause
        exit /b

        :missing_project
        echo The GRASS project or workspace is missing from this folder.
        pause
        exit /b 1

        :missing_grass
        echo GRASS GIS is required. Install GRASS or set GRASS_EXECUTABLE to its launcher.
        pause
        exit /b 1
        """.replace("\n", "\r\n");
  }
}
