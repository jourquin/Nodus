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

package edu.uclouvain.core.nodus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bbn.openmap.InformationDelegator;
import com.bbn.openmap.event.InfoDisplayEvent;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JLabel;
import javax.swing.JProgressBar;
import javax.swing.LookAndFeel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Exercises the real OpenMap progress widget without starting the application or opening a window.
 */
class NodusMapPanelProgressTest {
  private NodusMapPanel panel;
  private InformationDelegator infoDelegator;
  private JLabel taskLabel;
  private JProgressBar bar;
  private LookAndFeel previousLookAndFeel;
  private Class<?> nativeProgressUI;

  @BeforeEach
  void createPanel() throws Exception {
    previousLookAndFeel = UIManager.getLookAndFeel();
    UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
    SwingUtilities.invokeAndWait(
        () ->
            panel =
                new NodusMapPanel() {
                  @Override
                  public void setBusy(boolean busy) {
                    // No root frame or glass pane in this headless fixture.
                  }

                  @Override
                  public void resetText() {
                    // No project status text in this headless fixture.
                  }
                });
    // Inspect the actual widget without exposing a UI implementation detail in the public API.
    Field field = NodusMapPanel.class.getDeclaredField("infoDelegator");
    field.setAccessible(true);
    infoDelegator = (InformationDelegator) field.get(panel);
    bar = infoDelegator.getProgressBar();
    Field label = InformationDelegator.class.getDeclaredField("infoLineHolder2");
    label.setAccessible(true);
    taskLabel = (JLabel) label.get(infoDelegator);
    nativeProgressUI = bar.getUI().getClass();
  }

  @AfterEach
  void stopAnimation() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          panel.stopProgress();
          if (bar.isDisplayable()) {
            bar.removeNotify();
          }
        });
    UIManager.setLookAndFeel(previousLookAndFeel);
  }

  @Test
  void activityBarActuallyPaintsMovingFrames() throws Exception {
    CountDownLatch changed = new CountDownLatch(1);
    Timer[] sampler = new Timer[1];
    SwingUtilities.invokeAndWait(
        () -> {
          bar.setSize(180, 24);
          // A displayable peer activates Swing's animation timer without opening a window.
          bar.addNotify();
          panel.startProgress(0);
          int[] first = paintBar();
          assertTrue(Arrays.stream(first).anyMatch(pixel -> pixel != Color.WHITE.getRGB()));
          sampler[0] =
              new Timer(
                  50,
                  event -> {
                    if (!Arrays.equals(first, paintBar())) {
                      changed.countDown();
                    }
                  });
          sampler[0].start();
        });
    try {
      assertTrue(
          changed.await(5, TimeUnit.SECONDS), "Activity must visibly move, not just be flagged");
    } finally {
      SwingUtilities.invokeAndWait(() -> sampler[0].stop());
    }
  }

  /** Renders the real progress widget, including its current animation frame. */
  private int[] paintBar() {
    BufferedImage image =
        new BufferedImage(bar.getWidth(), bar.getHeight(), BufferedImage.TYPE_INT_RGB);
    Graphics2D graphics = image.createGraphics();
    graphics.setColor(Color.WHITE);
    graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
    bar.paint(graphics);
    graphics.dispose();
    return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
  }

  @Test
  void repeatedFittingChecksNeverFillAnIndeterminateBar() throws Exception {
    // Called off the EDT, as during parameter estimation in SwingWorker.
    panel.startProgress(0);
    for (int check = 0; check < 10000; check++) {
      assertTrue(panel.updateProgress("Estimating MNP for group 1"));
    }
    SwingUtilities.invokeAndWait(
        () -> {
          assertTrue(bar.isVisible());
          assertTrue(bar.isIndeterminate());
          assertEquals(0, bar.getValue());
          assertEquals("", bar.getString());
        });
    panel.stopProgress();
    SwingUtilities.invokeAndWait(
        () -> {
          assertFalse(bar.isVisible());
          assertFalse(bar.isIndeterminate());
        });
  }

  @Test
  void mouseInformationCannotEraseActiveTaskMessage() throws Exception {
    for (int length : new int[] {10, 0}) {
      panel.startProgress(length);
      panel.updateProgress("Assignment");
      SwingUtilities.invokeAndWait(
          () -> {
            assertEquals("  Assignment", taskLabel.getText());
            infoDelegator.requestInfoLine(new InfoDisplayEvent(panel.getMapBean(), ""));
            assertEquals("  Assignment", taskLabel.getText());
            infoDelegator.requestInfoLine(
                new InfoDisplayEvent(panel.getMapBean(), "Hovered link"));
            assertEquals("  Assignment", taskLabel.getText());
            infoDelegator.setAllLabels("");
            assertEquals("  Assignment", taskLabel.getText());
            infoDelegator.requestInfoLine(
                new InfoDisplayEvent(
                    panel.getMapBean(), "50 N", InformationDelegator.COORDINATE_INFO_LINE));
            assertEquals("50 N", infoDelegator.getInfoLineHolder().getText());
            panel.setText("Estimating modal choice");
            assertEquals("  Estimating modal choice", taskLabel.getText());
          });
      panel.updateProgress("Routing");
      SwingUtilities.invokeAndWait(() -> assertEquals("  Routing", taskLabel.getText()));
      panel.stopProgress();
      SwingUtilities.invokeAndWait(
          () -> {
            infoDelegator.requestInfoLine(
                new InfoDisplayEvent(panel.getMapBean(), "Hovered link"));
            assertEquals("Hovered link", taskLabel.getText());
          });
    }
  }

  @Test
  void progressModelChangesRunOnSwingThread() throws Exception {
    AtomicBoolean changedOffSwingThread = new AtomicBoolean();
    AtomicInteger changes = new AtomicInteger();
    SwingUtilities.invokeAndWait(
        () ->
            bar.addChangeListener(
                event -> {
                  changes.incrementAndGet();
                  if (!SwingUtilities.isEventDispatchThread()) {
                    changedOffSwingThread.set(true);
                  }
                }));

    panel.startProgress(10);
    for (int step = 0; step < 10; step++) {
      panel.updateProgress("Routing");
    }
    panel.stopProgress();
    SwingUtilities.invokeAndWait(
        () -> {
          assertFalse(changedOffSwingThread.get(), "Progress model must only change on the EDT");
          assertEquals(10, changes.get());
          assertEquals(100, bar.getValue());
          assertFalse(bar.isVisible());
        });
  }

  @Test
  void parallelProgressCountsEveryStepWithoutFloodingSwing() throws Exception {
    int workers = 8;
    int stepsPerWorker = 500;
    AtomicInteger displayed = new AtomicInteger();
    AtomicInteger lastValue = new AtomicInteger(-1);
    AtomicBoolean regressed = new AtomicBoolean();
    SwingUtilities.invokeAndWait(() -> bar.addChangeListener(event -> {
      displayed.incrementAndGet();
      int current = bar.getValue();
      if (current < lastValue.getAndSet(current)) {
        regressed.set(true);
      }
    }));
    panel.startProgress(workers * stepsPerWorker);
    ExecutorService pool = Executors.newFixedThreadPool(workers);
    CountDownLatch start = new CountDownLatch(1);
    try {
      List<Future<?>> jobs = new ArrayList<>();
      for (int worker = 0; worker < workers; worker++) {
        jobs.add(pool.submit(() -> {
          start.await();
          for (int step = 0; step < stepsPerWorker; step++) {
            panel.updateProgress("Routing");
          }
          return null;
        }));
      }
      start.countDown();
      for (Future<?> job : jobs) {
        job.get();
      }
      SwingUtilities.invokeAndWait(() -> {
        assertEquals(100, bar.getValue());
        assertFalse(regressed.get(), "Parallel updates must not move the bar backwards");
        assertTrue(displayed.get() <= 300, "Long tasks should not enqueue every step");
      });
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void subsequentTasksRestoreDeterminateProgressAndFinishNormally() throws Exception {
    panel.startProgress(0);
    panel.updateProgress("Preparing observations");
    panel.stopProgress();
    panel.startProgress(10);
    for (int step = 0; step < 4; step++) {
      panel.updateProgress("Routing");
    }
    SwingUtilities.invokeAndWait(
        () -> {
          assertFalse(bar.isIndeterminate());
          assertTrue(bar.isVisible());
          assertEquals(nativeProgressUI, bar.getUI().getClass());
          assertEquals(40, bar.getValue());
        });
    for (int step = 4; step < 10; step++) {
      panel.updateProgress("Routing");
    }
    SwingUtilities.invokeAndWait(() -> assertEquals(100, bar.getValue()));
  }
}
