/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU General Public License, version 3
 * or later. See http://www.gnu.org/licenses/.
 */

package edu.uclouvain.core.nodus.gui;

import com.bbn.openmap.Environment;
import com.bbn.openmap.util.I18n;
import com.sun.management.GarbageCollectionNotificationInfo;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.utils.SetJVMArgs;
import edu.uclouvain.core.nodus.utils.SetJVMArgs.HeapSettings;
import java.awt.Component;
import java.awt.GraphicsEnvironment;
import java.awt.KeyboardFocusManager;
import java.awt.Window;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.management.NotificationEmitter;
import javax.management.NotificationListener;
import javax.management.openmbean.CompositeData;
import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

/** Monitors retained heap after garbage collection and offers a larger heap for the next launch. */
public final class HeapMemoryMonitor implements AutoCloseable {
  private static final I18n i18n = Environment.getI18n();
  private final NodusMapPanel panel;
  private final Set<String> heapPools = new HashSet<>();
  private final List<NotificationEmitter> emitters = new ArrayList<>();
  private final Pressure pressure = new Pressure();
  private volatile boolean closed;
  private final NotificationListener listener = (notification, handback) -> {
    if (!closed && !pressure.warned
        && GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION.equals(
        notification.getType()) && notification.getUserData() instanceof CompositeData data) {
      recordCollection(GarbageCollectionNotificationInfo.from(data).getGcInfo()
          .getMemoryUsageAfterGc());
    }
  };
  private JDialog warning;

  /**
   * Registers listeners for garbage collection events.
   *
   * @param panel map panel that owns the memory warning
   */
  public HeapMemoryMonitor(NodusMapPanel panel) {
    this.panel = panel;
    for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
      if (pool.getType() == MemoryType.HEAP) {
        heapPools.add(pool.getName());
      }
    }
    for (var collector : ManagementFactory.getGarbageCollectorMXBeans()) {
      if (collector instanceof NotificationEmitter emitter) {
        try {
          emitter.addNotificationListener(listener, null, null);
          emitters.add(emitter);
        } catch (RuntimeException failure) {
          // A JVM may expose a collector without supporting notification registration.
          System.err.println("Cannot monitor garbage collections: " + failure.getMessage());
        }
      }
    }
  }

  private void recordCollection(Map<String, MemoryUsage> usage) {
    if (closed) {
      return;
    }
    long used = 0;
    for (String pool : heapPools) {
      MemoryUsage memory = usage.get(pool);
      if (memory != null) {
        used += memory.getUsed();
      }
    }
    if (pressure.record(used, Runtime.getRuntime().maxMemory(), System.nanoTime())) {
      SwingUtilities.invokeLater(() -> {
        if (!closed && panel.isShowing()) {
          showPressureWarning();
        }
      });
    }
  }

  /** Triggers one warning when retained heap usage stays high after repeated collections. */
  static final class Pressure {
    private int consecutive;
    private long firstHigh;
    private volatile boolean warned;

    synchronized boolean record(long used, long maximum, long now) {
      if (warned) {
        return false;
      }
      if (maximum <= 0 || used < maximum * 0.9) {
        consecutive = 0;
        return false;
      }
      if (consecutive++ == 0) {
        firstHigh = now;
      }
      if (consecutive >= 3 && now - firstHigh >= 5_000_000_000L) {
        warned = true;
        return true;
      }
      return false;
    }
  }

  /** Proposed maximum heap in MiB, or zero when no reasonable increase fits the machine. */
  static long recommendedMaximum(long current, long ram, long automatic) {
    if (current <= 0 || ram <= 0) {
      return 0;
    }
    if (automatic > current * 1.10) {
      return automatic;
    }
    long increased = Math.min((long) (current * 1.5), (long) (ram * 0.65));
    if (increased <= current * 1.10) {
      return 0;
    }
    return increased;
  }

  private record Advice(String message, boolean canUpdate, boolean automatic, long maximum) {}

  private static Advice advice(boolean heapExhausted, String reason) {
    long current = Runtime.getRuntime().maxMemory() / SetJVMArgs.MIB;
    long ram = SetJVMArgs.getTotalMemory() / SetJVMArgs.MIB;
    String message = heapExhausted
        ? text("Exhausted", "Nodus ran out of Java heap memory.")
        : text("Pressure", "The Java heap remains almost full after repeated garbage collections.");
    if (reason != null && !reason.isBlank()) {
      message += "\n" + reason;
    }
    message += "\n" + text("Current", "Current heap limit (MiB):") + " " + current
        + "\n" + text("Physical", "System RAM (MiB):") + " " + ram;
    HeapSettings settings;
    try {
      settings = SetJVMArgs.readHeapSettings();
    } catch (IOException failure) {
      settings = new HeapSettings(false, false, current);
    }
    if (settings.editable() && settings.maximumMiB() > current * 1.10) {
      return new Advice(message + "\n\n" + text("Pending_restart",
          "A larger heap is already configured. Restart Nodus to apply it."), false, false, 0);
    }
    long automatic = SetJVMArgs.automaticHeapMiB();
    long recommended = recommendedMaximum(current, ram, automatic);
    if ("32".equals(System.getProperty("sun.arch.data.model"))) {
      recommended = Math.min(recommended, 1433);
    }
    if (recommended <= current) {
      return new Advice(message + "\n\n" + text("No_increase",
          "The heap already uses a substantial share of RAM. Consider reducing the project or"
              + " computing with fewer threads."), false, false, 0);
    }
    boolean useAutomatic = recommended == automatic;
    String argument = useAutomatic ? "-XX:MaxRAMPercentage=45.0" : "-Xmx" + recommended + "m";
    if (useAutomatic && "32".equals(System.getProperty("sun.arch.data.model"))) {
      argument = "-Xmx" + recommended + "m";
    }
    message += "\n\n" + text("Increase", "For the next launch, increase the heap to approximately")
        + " " + recommended + " MiB.\n" + text("Script", "JVM arguments file:") + "\n"
        + SetJVMArgs.getScriptPath() + "\n" + text("Option", "Heap option:") + " " + argument
        + "\n" + text("Restart", "Restart Nodus to apply this change.");
    if (!settings.editable()) {
      message += "\n" + text("Manual", "In this custom launcher, replace the existing heap sizing"
          + " options (-Xmx, -Xms and RAM percentages) with the heap option above.");
    }
    return new Advice(message, settings.editable(), useAutomatic, recommended);
  }

  private static String text(String key, String fallback) {
    return i18n.get(HeapMemoryMonitor.class, key, fallback);
  }

  private static void apply(Component parent, Advice advice) {
    try {
      HeapSettings settings = SetJVMArgs.readHeapSettings();
      if (settings.editable()
          && settings.maximumMiB() > Runtime.getRuntime().maxMemory() / SetJVMArgs.MIB * 1.10) {
        JOptionPane.showMessageDialog(parent, text("Pending_restart",
            "A larger heap is already configured. Restart Nodus to apply it."));
        return;
      }
      SetJVMArgs.writeHeapSettings(advice.automatic(), advice.maximum());
      JOptionPane.showMessageDialog(parent, text("Saved",
          "Heap settings saved. Restart Nodus to apply them."));
    } catch (IOException | IllegalArgumentException failure) {
      JOptionPane.showMessageDialog(
          parent,
          text("Save_failed", "Unable to save heap settings:") + " " + failure.getMessage(),
          text("Title", "Java heap memory"),
          JOptionPane.ERROR_MESSAGE);
    }
  }

  private void showPressureWarning() {
    Advice advice = advice(false, null);
    String update = text("Update", "Update configuration");
    String dismiss = text("Dismiss", "Dismiss");
    Object[] options = advice.canUpdate() ? new Object[] {update, dismiss} : new Object[] {dismiss};
    JOptionPane pane = new JOptionPane(advice.message(), JOptionPane.WARNING_MESSAGE,
        JOptionPane.DEFAULT_OPTION, null, options, dismiss);
    warning = pane.createDialog(dialogParent(panel), text("Title", "Java heap memory"));
    JDialog dialog = warning;
    warning.setModal(false);
    warning.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
    pane.addPropertyChangeListener(JOptionPane.VALUE_PROPERTY, event -> {
      if (event.getNewValue() != JOptionPane.UNINITIALIZED_VALUE) {
        dialog.dispose();
        if (!closed && update.equals(event.getNewValue()) && advice.canUpdate()) {
          apply(dialogParent(panel), advice);
        }
      }
    });
    warning.setVisible(true);
  }

  private static Component dialogParent(NodusMapPanel panel) {
    Window active = KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
    return active != null ? active : panel;
  }

  /**
   * Reports heap exhaustion and offers a configuration change before the caller's cleanup.
   *
   * @param panel map panel that owns the warning
   * @param error memory allocation failure to report
   */
  public static void showOutOfMemory(NodusMapPanel panel, OutOfMemoryError error) {
    String reason = error.getMessage();
    String lower = reason == null ? "" : reason.toLowerCase(Locale.ROOT);
    boolean heapExhausted = lower.contains("java heap") || lower.contains("gc overhead");
    if (GraphicsEnvironment.isHeadless()) {
      panel.showAssignmentMessage(text(heapExhausted ? "Exhausted" : "Other_memory",
          "Nodus ran out of memory.") + " "
          + (reason == null ? "" : reason), JOptionPane.ERROR_MESSAGE);
      return;
    }
    Runnable show = () -> {
      Component parent = dialogParent(panel);
      if (!heapExhausted) {
        JOptionPane.showMessageDialog(parent, text("Other_memory", "Nodus ran out of memory.")
            + "\n" + (reason == null ? "" : reason), text("Title", "Java heap memory"),
            JOptionPane.ERROR_MESSAGE);
        return;
      }
      Advice advice = advice(true, reason);
      String dismiss = text("Dismiss", "Dismiss");
      if (advice.canUpdate()) {
        int selected = JOptionPane.showOptionDialog(parent, advice.message(),
            text("Title", "Java heap memory"),
            JOptionPane.DEFAULT_OPTION, JOptionPane.ERROR_MESSAGE,
            null, new Object[] {text("Update", "Update configuration"), dismiss}, dismiss);
        if (selected == 0) {
          apply(parent, advice);
        }
      } else {
        JOptionPane.showMessageDialog(parent, advice.message(), text("Title", "Java heap memory"),
            JOptionPane.ERROR_MESSAGE);
      }
    };
    if (SwingUtilities.isEventDispatchThread()) {
      show.run();
    } else {
      try {
        SwingUtilities.invokeAndWait(show);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      } catch (InvocationTargetException failure) {
        System.err.println(failure.getCause());
      }
    }
  }

  @Override
  public void close() {
    closed = true;
    for (NotificationEmitter emitter : emitters) {
      try {
        emitter.removeNotificationListener(listener);
      } catch (javax.management.ListenerNotFoundException ignored) {
        // Already removed.
      }
    }
    emitters.clear();
    if (warning != null) {
      if (SwingUtilities.isEventDispatchThread()) {
        warning.dispose();
      } else {
        SwingUtilities.invokeLater(warning::dispose);
      }
    }
  }
}
