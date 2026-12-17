/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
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

/**
 * Map annotations, scale bars, compass graphics and supplementary images.
 *
 * <p>{@link com.bbn.openmap.layer.NodusLabelLayer} adds editable text to an OpenMap label layer.
 * {@link com.bbn.openmap.layer.LegendLayer} displays project result legends and a scale bar.
 * {@link com.bbn.openmap.layer.ScaleAndCompassLayer} prepares scale, compass, copyright and image
 * graphics for additional OpenMap layers.
 *
 * <p>These layers annotate the map display. Transport-network geometry and assignment results are
 * managed by the Nodus shapefile layers and computation packages.
 */
package com.bbn.openmap.layer;
