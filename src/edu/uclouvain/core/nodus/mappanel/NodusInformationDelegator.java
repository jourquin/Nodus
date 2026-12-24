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

package edu.uclouvain.core.nodus.mappanel;

import com.bbn.openmap.InformationDelegator;
import javax.swing.JProgressBar;

/** Keeps the current task description visible while OpenMap reports mouse information. */
public final class NodusInformationDelegator extends InformationDelegator {
  private static final long serialVersionUID = 1L;

  /** Creates an information delegator that keeps progress messages visible. */
  public NodusInformationDelegator() {}

  /** Explicit messages, including OpenMap's progress events, own the task label. */
  @Override
  public void setLabel(String message) {
    super.setLabel(message, MAP_OBJECT_INFO_LINE);
  }

  /**
   * OpenMap uses indexed updates for hover information and map resets. While a task is running,
   * only the coordinate and other information lines may be updated by those events.
   */
  @Override
  public void setLabel(String message, int location) {
    JProgressBar bar = getProgressBar();
    if (location == MAP_OBJECT_INFO_LINE && bar != null && bar.isVisible()) {
      return;
    }
    super.setLabel(message, location);
  }
}
