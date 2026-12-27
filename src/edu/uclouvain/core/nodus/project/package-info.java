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

/**
 * Implementation helpers for {@link edu.uclouvain.core.nodus.NodusProject}.
 *
 * <p>These classes manage project cleanup, layers, IDs, scenarios and styles. {@link
 * edu.uclouvain.core.nodus.project.ProjectLocker} controls access to the project, and {@link
 * edu.uclouvain.core.nodus.project.LayerFileSave} stages and recovers layer file replacements.
 * {@link edu.uclouvain.core.nodus.project.ProjectTableNames} handles database table renames
 * requested in Project preferences. Scripts and plugins use {@link
 * edu.uclouvain.core.nodus.NodusProject} as the stable extension point.
 */
package edu.uclouvain.core.nodus.project;
