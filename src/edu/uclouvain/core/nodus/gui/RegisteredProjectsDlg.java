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

package edu.uclouvain.core.nodus.gui;

import com.bbn.openmap.Environment;
import edu.uclouvain.core.nodus.swing.EscapeDialog;
import edu.uclouvain.core.nodus.utils.NodusPreferences;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;

/** Displays local project approvals and lets the user revoke them. */
final class RegisteredProjectsDlg extends EscapeDialog {
  private static final long serialVersionUID = 1L;

  private final Path home;
  private final DefaultListModel<String> projects = new DefaultListModel<>();
  private final JList<String> projectList = new JList<>(projects);
  private final JScrollPane scrollPane = new JScrollPane(projectList);
  private final JButton unregister = new JButton(text("Unregister", "Unregister"));

  static void showDialog(JDialog owner) {
    try {
      Path home = Path.of(System.getProperty("user.home"));
      RegisteredProjectsDlg dialog =
          new RegisteredProjectsDlg(owner, home, NodusPreferences.getRegisteredProjects(home));
      dialog.setVisible(true);
      dialog.dispose();
    } catch (IOException | SecurityException e) {
      JOptionPane.showMessageDialog(owner,
          text("Read_failed", "Could not read the registered projects.") + "\n" + e.getMessage(),
          text("Title", "Registered projects"), JOptionPane.ERROR_MESSAGE);
    }
  }

  private RegisteredProjectsDlg(JDialog owner, Path home, List<String> registeredProjects) {
    super(owner, text("Title", "Registered projects"), true);
    this.home = home;

    projects.addAll(registeredProjects);
    projectList.getAccessibleContext().setAccessibleName(getTitle());
    projectList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    projectList.addListSelectionListener(
        event -> unregister.setEnabled(!projectList.isSelectionEmpty()));
    unregister.setEnabled(false);
    unregister.addActionListener(event -> unregisterSelected());
    scrollPane.setPreferredSize(new Dimension(560, 210));
    showEmptyState();

    JButton close = new JButton(text("Close", "Close"));
    close.addActionListener(event -> setVisible(false));
    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 8, 0));
    buttons.add(unregister);
    buttons.add(close);

    JPanel content = new JPanel(new BorderLayout(0, 10));
    content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
    content.add(new JLabel(text("Next_open",
        "Revoking approval takes effect the next time you open the project.")),
        BorderLayout.NORTH);
    content.add(scrollPane, BorderLayout.CENTER);
    content.add(buttons, BorderLayout.SOUTH);
    setContentPane(content);
    getRootPane().setDefaultButton(close);
    pack();
    setLocationRelativeTo(owner);
  }

  private void unregisterSelected() {
    String path = projectList.getSelectedValue();
    if (path == null) {
      return;
    }
    Object[] options = {unregister.getText(), text("Cancel", "Cancel")};
    int choice = JOptionPane.showOptionDialog(this,
        text("Confirm", "Unregister this project?") + "\n" + path, getTitle(),
        JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[1]);
    if (choice != 0) {
      return;
    }
    try {
      NodusPreferences.unregisterProject(home, path);
      projects.removeElement(path);
      showEmptyState();
    } catch (IOException | SecurityException e) {
      JOptionPane.showMessageDialog(this,
          text("Write_failed", "Could not unregister the project.") + "\n" + e.getMessage(),
          getTitle(), JOptionPane.ERROR_MESSAGE);
    }
  }

  private void showEmptyState() {
    if (projects.isEmpty()) {
      scrollPane.setViewportView(new JLabel(text("Empty", "No registered projects."),
          SwingConstants.CENTER));
    }
  }

  private static String text(String key, String fallback) {
    return Environment.getI18n().get(RegisteredProjectsDlg.class, key, fallback);
  }
}
