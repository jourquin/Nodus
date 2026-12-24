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

import com.bbn.openmap.Environment;
import com.bbn.openmap.InformationDelegator;
import com.bbn.openmap.event.ProgressEvent;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.core.nodus.NodusMapPanel;
import java.awt.Color;
import java.awt.Cursor;

/** Tracks progress, nested busy state and cancellation for one map panel. */
public final class MapProgress {
  /**
   * Control variables for the progress bar, as the "setBusy" method can be called several times
   * with "true".
   */
  private int busyDepth = 0;
  /** Cancellation requested by the UI and checked by the thread performing the task. */
  private volatile boolean canceled;
  /** A multi-phase computation can keep cancellation active between progress bars. */
  private volatile boolean cancellableTask;
  /** Confirmed cancellation remains effective for the rest of that computation. */
  private boolean cancellationConfirmed;
  /** Control variables for the progress bar. */
  private int currentTask = 0;
  /** Control variables for the displayed cursor. */
  private Cursor defaultBeanCursor = null;
  /** Control variables for the progress bar. */
  private volatile int taskLength = 0;
  /** True when task duration is unknown and progress checks must not advance a percentage. */
  private boolean indeterminateProgress;
  /** True while the portable activity animation replaces the native macOS progress renderer. */
  private boolean portableProgressUI;

  private static final I18n i18n = Environment.getI18n();
  private final NodusMapPanel panel;
  private final InformationDelegator infoDelegator;

  /**
   * Creates a progress controller for a map panel.
   *
   * @param panel panel whose busy state is tracked
   * @param infoDelegator OpenMap progress event handler
   */
  public MapProgress(NodusMapPanel panel, InformationDelegator infoDelegator) {
    this.panel = panel;
    this.infoDelegator = infoDelegator;
  }

  /**
   * Cancels a ProgressBar. See OpenMap documentation for more details on the progress bar mechanism
   * implemented on the MapBean.
   */
  public void cancelLongTask() {
    if (taskLength > 0 || cancellableTask) {
      java.awt.Toolkit.getDefaultToolkit().beep();
      canceled = true;
    }
  }

  /** Keeps cancellation active across all progress phases of a single computation. */
  public synchronized void beginCancellableTask() {
    canceled = false;
    cancellationConfirmed = false;
    cancellableTask = true;
  }

  /** Clears the computation's cancellation state after its worker has finished. */
  public synchronized void endCancellableTask() {
    cancellableTask = false;
    canceled = false;
    cancellationConfirmed = false;
  }

  /**
   * Checks for confirmed cancellation, including requests made since the last progress update.
   *
   * @return true if cancellation has been confirmed
   */
  public synchronized boolean isTaskCancelled() {
    if (cancellationConfirmed) {
      return true;
    }
    if (canceled) {
      canceled = false;
      if (panel.confirmTaskCancellation()) {
        cancellationConfirmed = cancellableTask;
        panel.stopProgress();
        panel.setText(i18n.get(NodusMapPanel.class, "Task_aborted", "Task aborted"));
        return true;
      }
    }
    return false;
  }

  /**
   * Sets the wait cursor in the MapPanel.
   *
   * @param busy If true, set the wait cursor, else sets the default cursor.
   */
  public void setBusy(boolean busy) {

    if (busy) {
      busyDepth++;
    } else {
      busyDepth--;
    }

    if (busyDepth < 0) {
      busyDepth = 0;
    }

    if (busy && busyDepth == 1) {
      defaultBeanCursor = panel.getMapBean().getCursor();
      panel.getRootPane().getGlassPane().setVisible(true);
      panel.getRootPane().getGlassPane().setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
    } else if (!busy && busyDepth == 0) {
      panel
          .getRootPane()
          .getGlassPane()
          .setCursor(Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR));
      panel.getRootPane().getGlassPane().setVisible(false);
      panel.getMapBean().setCursor(defaultBeanCursor);
    }
  }

  /**
   * Starts a new ProgressBar. See OpenMap documentation for more details on the progress bar
   * mechanism implemented on the MapBean.
   *
   * @param finishedValue The max value to reach; zero or negative selects an activity indicator for
   *     work whose total is unknown.
   */
  public synchronized void startProgress(int finishedValue) {
    // Replacing the current phase still owns only one busy reference.
    if (taskLength == 0) {
      panel.setBusy(true);
    }
    taskLength = Math.max(1, finishedValue);
    indeterminateProgress = finishedValue <= 0;
    currentTask = 0;
    if (!cancellableTask) {
      canceled = false;
    }

    ProgressEvent evt =
        new ProgressEvent(panel.getMapBean(), ProgressEvent.START, "", taskLength, 0);
    displayProgress(evt, indeterminateProgress);
  }

  /**
   * Ends a ProgressBar. See OpenMap documentation for more details on the progress bar mechanism
   * implemented on the MapBean.
   */
  public synchronized void stopProgress() {
    final boolean progressRunning = taskLength > 0;
    ProgressEvent evt = new ProgressEvent(panel.getMapBean(), ProgressEvent.DONE, "", 0, 0);
    indeterminateProgress = false;
    displayProgress(evt, false);
    panel.resetText();
    taskLength = 0;
    currentTask = 0;
    // Cleanup may stop an already finished phase. Do not release another operation's cursor.
    if (progressRunning) {
      panel.setBusy(false);
    }
  }

  /**
   * Advances progress by one step, refreshing the display only at the requested interval.
   *
   * <p>Every call still checks cancellation. Determinate tasks count each call as a step;
   * indeterminate tasks update only their status text. Expensive loops can avoid sending a GUI
   * event for every item while retaining accurate progress and prompt cancellation checks. The
   * first and final steps are always displayed. Large tasks also limit display events so the Swing
   * queue can keep up with parallel workers. Calls are serialized to preserve every count and the
   * order of progress events.
   *
   * @param msg The message to display.
   * @param displayInterval Number of steps between display updates; values below one mean one.
   * @return False if the user confirmed cancellation.
   */
  public synchronized boolean updateProgress(String msg, int displayInterval) {
    if (isTaskCancelled()) {
      return false;
    }

    if (!indeterminateProgress) {
      currentTask++;
    }
    int effectiveInterval = Math.max(Math.max(1, displayInterval), taskLength / 250);
    if (effectiveInterval > 1
        && currentTask > 1
        && currentTask < taskLength
        && currentTask % effectiveInterval != 0) {
      return true;
    }

    ProgressEvent evt =
        new ProgressEvent(
            panel.getMapBean(), ProgressEvent.UPDATE, "  " + msg, taskLength, currentTask);
    displayProgress(evt, indeterminateProgress);

    return true;
  }

  /** Preserves status-message ordering and updates the activity animation on the Swing thread. */
  private void displayProgress(ProgressEvent event, boolean indeterminate) {
    Runnable update =
        () -> {
          // OpenMap changes the Swing model synchronously. Keep those changes on the EDT along
          // with renderer replacement, or Aqua's model listener can run during UI uninstallation.
          infoDelegator.updateProgress(event);
          if (event.getType() == ProgressEvent.UPDATE) {
            return;
          }
          javax.swing.JProgressBar bar = infoDelegator.getProgressBar();
          if (bar != null) {
            // Aqua's native indeterminate bar can appear empty on macOS. Swing's basic renderer
            // paints a moving segment itself, independently of the native animation support.
            if (indeterminate
                && "com.apple.laf.AquaProgressBarUI".equals(bar.getUI().getClass().getName())) {
              bar.setUI(new javax.swing.plaf.basic.BasicProgressBarUI());
              // Aqua declares a black foreground because its native renderer supplies the accent
              // itself. Use the system selection accent for the portable renderer instead.
              Color accent = javax.swing.UIManager.getColor("List.selectionBackground");
              bar.setForeground(
                  new javax.swing.plaf.ColorUIResource(
                      accent != null ? accent : new Color(0, 122, 255)));
              portableProgressUI = true;
            } else if (!indeterminate && portableProgressUI) {
              bar.setIndeterminate(false);
              bar.updateUI();
              portableProgressUI = false;
            }
            bar.setIndeterminate(indeterminate);
            bar.setString(indeterminate ? "" : null);
          }
        };
    if (javax.swing.SwingUtilities.isEventDispatchThread()) {
      update.run();
    } else {
      javax.swing.SwingUtilities.invokeLater(update);
    }
  }

  /**
   * Reports whether at least one operation has marked the panel busy.
   *
   * @return true while the busy depth is positive
   */
  public boolean isBusy() {
    return busyDepth > 0;
  }
}
