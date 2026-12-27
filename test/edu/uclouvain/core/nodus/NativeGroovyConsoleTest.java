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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import edu.uclouvain.core.nodus.extensions.NodusGroovyShell;
import edu.uclouvain.core.nodus.mappanel.NativeGroovyConsole;
import groovy.console.ui.Console;
import groovy.console.ui.HistoryRecord;
import groovy.console.ui.SystemOutputInterceptor;
import groovy.lang.Binding;
import groovy.lang.Closure;
import groovy.lang.Tuple2;
import java.awt.event.ActionEvent;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.AbstractAction;
import javax.swing.JLabel;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import org.codehaus.groovy.runtime.InvokerHelper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NativeGroovyConsoleTest {
  @Test
  void dynamicRunLookupExecutesGroovysOwnSourceRunner(@TempDir Path directory) throws Exception {
    Console console = NativeGroovyConsole.createConsole();
    Path scriptFile = directory.resolve("scripts with spaces").resolve("Tool.groovy");
    console.setScriptFile(scriptFile.toFile());
    console.setVariable("expectedScriptFile", scriptFile.toAbsolutePath().normalize());
    console.setVariable("count", 0);
    // Exercise the lookup used when the closure dispatches against Nodus's subclass.
    var constructor =
        Class.forName(Console.class.getName() + "$GroovySourceType")
            .getDeclaredConstructor(Console.class);
    constructor.setAccessible(true);
    Object sourceType = constructor.newInstance(console);
    HistoryRecord record = new HistoryRecord();
    String script = "class Tool {}\nassert nodusScriptFile == expectedScriptFile\ncount += 1";
    record.setAllText(script + "\ncount += 10");
    record.setSelectionStart(0);
    record.setSelectionEnd(script.length());

    var selected =
        (Tuple2<?, ?>)
            InvokerHelper.invokeMethod(console, "doRun", new Object[] {true, sourceType, record});
    assertEquals(1, selected.getV1());
    assertFalse(console.getShell().getContext().hasVariable(NodusGroovyShell.SCRIPT_FILE_VARIABLE));
    var whole =
        (Tuple2<?, ?>)
            InvokerHelper.invokeMethod(console, "doRun", new Object[] {false, sourceType, record});
    assertEquals(12, whole.getV1());
    assertFalse(console.getShell().getContext().hasVariable(NodusGroovyShell.SCRIPT_FILE_VARIABLE));

    console.setScriptFile(null);
    record.setAllText("assert !binding.hasVariable('nodusScriptFile')\ncount");
    var unsaved =
        (Tuple2<?, ?>)
            InvokerHelper.invokeMethod(console, "doRun", new Object[] {false, sourceType, record});
    assertEquals(12, unsaved.getV1());
  }

  @Test
  void runActionExecutesTheSameNamedScriptRepeatedlyInOneConsole() throws Exception {
    Console console = NativeGroovyConsole.createConsole();
    SwingUtilities.invokeAndWait(
        () -> {
          AbstractAction action =
              new AbstractAction() {
                private static final long serialVersionUID = 1L;

                @Override
                public void actionPerformed(ActionEvent event) {}
              };
          console.setStatusLabel(new JLabel());
          console.setPrevHistoryAction(action);
          console.setNextHistoryAction(action);
          console.setInterruptAction(action);
          console.setSaveOnRun(false);
          console.setInputArea(new JTextPane());
          console.setOutputArea(new JTextPane());
          console.setShowScriptInOutput(false);
          console.setVisualizeScriptResults(false);
          console.setSystemOutInterceptor(
              new SystemOutputInterceptor(
                  new Closure<Boolean>(console) {
                    private static final long serialVersionUID = 1L;

                    @SuppressWarnings("unused") // Invoked dynamically through Closure.call(...).
                    public Boolean doCall(Object id, String output) {
                      return true;
                    }
                  }));
          console.setScriptFile(new File("Tool.groovy"));
          console.getInputArea().setText("class Tool {}\ncount += 1");
          console.setVariable("count", 0);
        });
    for (int run = 1; run <= 4; run++) {
      AtomicReference<Thread> worker = new AtomicReference<>();
      SwingUtilities.invokeAndWait(
          () -> {
            console.runScript();
            worker.set(console.getRunThread());
          });
      Thread thread = worker.get();
      if (thread != null) {
        thread.join(5000);
        assertFalse(thread.isAlive(), "Groovy console run did not finish");
      }
      SwingUtilities.invokeAndWait(() -> {});
      assertEquals(run, console.getHistory().size());
      HistoryRecord record = (HistoryRecord) console.getHistory().get(run - 1);
      assertNull(record.getException(), "Run " + run + " failed");
      assertEquals(run, record.getResult());
    }
  }

  @Test
  void matchingClassAndFileNamesWorkBeforeAndAfterNativeShellReset() {
    Console console = NativeGroovyConsole.createConsole();
    Object panel = new Object();
    console.setVariable("nodusMapPanel", panel);
    String source = "class Tool { def panel }\nnew Tool(panel: nodusMapPanel).panel";

    // The native console runs editor text through the List-argument overload.
    assertSame(panel, console.getShell().run(source, "Tool.groovy", List.of()));
    Binding binding = new Binding();
    binding.setVariable("nodusMapPanel", panel);
    console.newScript(console.getShell().getClassLoader(), binding);
    assertSame(panel, console.getShell().run(source, "Tool.groovy", List.of()));
    assertEquals(
        List.of("first", "second"),
        console.getShell().run("args.toList()", "Arguments.groovy", List.of("first", "second")));
  }

  @Test
  void resettingNativeShellRetainsGroovyThreadInterruptionSupport() {
    Console console = NativeGroovyConsole.createConsole();
    console.setThreadInterrupt(true);
    console.newScript(console.getShell().getClassLoader(), new Binding());
    try {
      Thread.currentThread().interrupt();
      assertThrows(
          InterruptedException.class,
          () -> console.getShell().run("return 42", "Interrupted.groovy", List.of()));
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  void newNativeWindowCopiesBindingsAndKeepsNodusScriptNaming() {
    Console parent = NativeGroovyConsole.createConsole();
    Object panel = new Object();
    parent.setVariable("nodusMapPanel", panel);
    Console child = NativeGroovyConsole.createConsole(parent);

    assertSame(
        panel,
        child
            .getShell()
            .run(
                "class Tool { def panel }\nnew Tool(panel: nodusMapPanel).panel",
                "Tool.groovy",
                List.of()));
    child.setVariable("nodusMapPanel", "changed in child");
    assertSame(panel, parent.getShell().getVariable("nodusMapPanel"));
    child.newScript(child.getShell().getClassLoader(), new Binding());
    assertEquals(
        "Tool",
        child.getShell().run("class Tool {}\nnew Tool().class.name", "Tool.groovy", List.of()));
  }

  @Test
  void mouseSelectionCopiesReadOnlyOutputBeforeFocusArrives() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Console console = new Console();
          CopyPane input = new CopyPane();
          CopyPane output = new CopyPane();
          console.setInputArea(input);
          console.setOutputArea(output);
          output.setEditable(false);
          output.setText("Exception thrown\nNo such property: openProject");
          output.selectAll();
          console.setCopyFromComponent(input);
          NativeGroovyConsole.configureCopyTarget(console);

          // A popup Copy command can run before Swing delivers a focus change.
          MouseEvent press =
              new MouseEvent(
                  output, MouseEvent.MOUSE_PRESSED, 0, 0, 0, 0, 1, true, MouseEvent.BUTTON3);
          for (MouseListener listener : output.getMouseListeners()) {
            listener.mousePressed(press);
          }
          console.copy(new ActionEvent(output, ActionEvent.ACTION_PERFORMED, "Copy"));

          assertEquals(output.getSelectedText(), output.copied);
          assertNull(input.copied);
          assertFalse(output.isEditable());
        });
  }

  @Test
  void returningToEditorRestoresCopyAndSelectAllTarget() throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          Console console = new Console();
          CopyPane input = new CopyPane();
          CopyPane output = new CopyPane();
          console.setInputArea(input);
          console.setOutputArea(output);
          input.setText("println 'script'");
          output.setText("script output");
          output.selectAll();
          NativeGroovyConsole.configureCopyTarget(console);
          console.focusGained(new FocusEvent(output, FocusEvent.FOCUS_GAINED));

          FocusEvent focus = new FocusEvent(input, FocusEvent.FOCUS_GAINED);
          for (FocusListener listener : input.getFocusListeners()) {
            listener.focusGained(focus);
          }
          ActionEvent action = new ActionEvent(input, ActionEvent.ACTION_PERFORMED, "Copy");
          console.selectAll(action);
          console.copy(action);

          assertEquals("println 'script'", input.copied);
          assertNull(output.copied);
        });
  }

  /** Captures the copy request without reading or modifying the system clipboard. */
  private static class CopyPane extends JTextPane {
    private static final long serialVersionUID = 8977758967994904915L;
    private String copied;

    @Override
    public void copy() {
      copied = getSelectedText();
    }
  }
}
