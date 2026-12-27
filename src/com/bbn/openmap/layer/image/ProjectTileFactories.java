/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 *
 * <p>Center for Operations Research and Econometrics (CORE)
 *
 * <p>http://www.uclouvain.be
 *
 * <p>This file is part of Nodus.
 *
 * <p>Nodus is free software: you can redistribute it and/or modify it under the terms of the GNU
 * General Public License as published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * <p>This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * <p>You should have received a copy of the GNU General Public License along with this program. If
 * not, see http://www.gnu.org/licenses/.
 */

package com.bbn.openmap.layer.image;

import com.bbn.openmap.dataAccess.mapTile.DebugMapTileFactory;
import com.bbn.openmap.dataAccess.mapTile.GoogleMapTileFactory;
import com.bbn.openmap.dataAccess.mapTile.ServerMapTileFactory;
import com.bbn.openmap.dataAccess.mapTile.StandardMapTileFactory;

/** Tile factories that treat the root as a data location, without loading configuration or JARs. */
public final class ProjectTileFactories {
  private ProjectTileFactories() {}

  /** Loads standard map tiles using only the supplied layer configuration. */
  public static final class Standard extends StandardMapTileFactory {
    /** Creates a standard tile factory for a project layer. */
    public Standard() {}

    @Override
    public void setRootDir(String directory) {
      rootDir = directory;
      rootDirProperty = directory;
      setTilePathBuilder(null);
    }
  }

  /** Loads and caches server tiles using only the supplied layer configuration. */
  public static final class Server extends ServerMapTileFactory {
    /** Creates a server tile factory for a project layer. */
    public Server() {}

    @Override
    public void setRootDir(String directory) {
      rootDir = directory;
      rootDirProperty = directory;
      setTilePathBuilder(null);
    }
  }

  /** Loads Google tiles using only the supplied layer configuration. */
  public static final class Google extends GoogleMapTileFactory {
    /** Creates a Google tile factory for a project layer. */
    public Google() {}

    @Override
    public void setRootDir(String directory) {
      rootDir = directory;
      rootDirProperty = directory;
      setTilePathBuilder(null);
    }
  }

  /** Generates diagnostic tiles using only the supplied layer configuration. */
  public static final class Debug extends DebugMapTileFactory {
    /** Creates a diagnostic tile factory for a project layer. */
    public Debug() {}

    @Override
    public void setRootDir(String directory) {
      rootDir = directory;
      rootDirProperty = directory;
      setTilePathBuilder(null);
    }
  }
}
