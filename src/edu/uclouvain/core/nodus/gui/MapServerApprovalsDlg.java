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
import edu.uclouvain.core.nodus.utils.NodusPreferences.MapServerApproval;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

/** Lists remembered map servers and revokes approval for individual project and server pairs. */
final class MapServerApprovalsDlg extends EscapeDialog {
  /** Serialization version for this Swing component. */
  private static final long serialVersionUID = 1L;

  /** User home directory containing the saved project approvals. */
  private final Path home;
  /** Read-only model with the resolved project path and origin for each approval. */
  private final DefaultTableModel approvals = new DefaultTableModel(
      new String[] {text("Project", "Project path"), text("Server", "Server origin")}, 0) {
    /** Serialization version for this Swing component. */
    private static final long serialVersionUID = 1L;

    @Override
    public boolean isCellEditable(int row, int column) {
      return false;
    }
  };
  /** Sortable view of remembered approvals. */
  private final JTable table = new JTable(approvals);
  /** Viewport shared by the table and the empty-state message. */
  private final JScrollPane scrollPane = new JScrollPane(table);
  /** Revokes the currently selected approval after confirmation. */
  private final JButton revoke = new JButton(text("Revoke", "Revoke approval"));

  /** Loads saved approvals and presents the modal dialog for the preferences window. */
  static void showDialog(JDialog owner) {
    try {
      Path home = Path.of(System.getProperty("user.home"));
      MapServerApprovalsDlg dialog =
          new MapServerApprovalsDlg(owner, home, NodusPreferences.getMapServerApprovals(home));
      dialog.setVisible(true);
      dialog.dispose();
    } catch (IOException | SecurityException e) {
      JOptionPane.showMessageDialog(owner,
          text("Read_failed", "Could not read the remembered map servers.") + "\n" + e.getMessage(),
          text("Title", "Map server approvals"), JOptionPane.ERROR_MESSAGE);
    }
  }

  /** Builds the approval table and binds the selection to the revoke action. */
  private MapServerApprovalsDlg(JDialog owner, Path home, List<MapServerApproval> remembered) {
    super(owner, text("Title", "Map server approvals"), true);
    this.home = home;
    for (MapServerApproval approval : remembered) {
      approvals.addRow(new String[] {approval.projectPath(), approval.origin()});
    }

    table.getAccessibleContext().setAccessibleName(getTitle());
    table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    table.getTableHeader().setReorderingAllowed(false);
    table.getColumnModel().getColumn(0).setPreferredWidth(480);
    table.getColumnModel().getColumn(1).setPreferredWidth(230);
    DefaultTableCellRenderer renderer = new DefaultTableCellRenderer();
    renderer.putClientProperty("html.disable", true);
    table.setDefaultRenderer(Object.class, renderer);
    table.setAutoCreateRowSorter(true);
    table.getSelectionModel().addListSelectionListener(
        event -> revoke.setEnabled(table.getSelectedRow() >= 0));
    revoke.setEnabled(false);
    revoke.addActionListener(event -> revokeSelected());
    scrollPane.setPreferredSize(new Dimension(710, 240));
    showEmptyState();

    JButton close = new JButton(text("Close", "Close"));
    close.addActionListener(event -> setVisible(false));
    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 8, 0));
    buttons.add(revoke);
    buttons.add(close);

    JPanel content = new JPanel(new BorderLayout(0, 10));
    content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
    content.add(new JLabel(text("Next_open",
        "Revoking a saved approval takes effect the next time you open the project.")),
        BorderLayout.NORTH);
    content.add(scrollPane, BorderLayout.CENTER);
    content.add(buttons, BorderLayout.SOUTH);
    setContentPane(content);
    getRootPane().setDefaultButton(close);
    pack();
    setLocationRelativeTo(owner);
  }

  /** Resolves the selected model row and removes it after the preference update succeeds. */
  private void revokeSelected() {
    int selection = table.getSelectedRow();
    if (selection < 0) {
      return;
    }
    int row = table.convertRowIndexToModel(selection);
    MapServerApproval approval = new MapServerApproval(
        (String) approvals.getValueAt(row, 0), (String) approvals.getValueAt(row, 1));
    Object[] options = {revoke.getText(), text("Cancel", "Cancel")};
    int choice = JOptionPane.showOptionDialog(this,
        text("Confirm", "Revoke this map server approval?")
            + "\n" + approval.projectPath() + "\n" + approval.origin(),
        getTitle(), JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
        options, options[1]);
    if (choice != 0) {
      return;
    }
    try {
      NodusPreferences.revokeMapServer(home, approval);
      table.clearSelection();
      approvals.removeRow(row);
      showEmptyState();
    } catch (IOException | SecurityException e) {
      JOptionPane.showMessageDialog(this,
          text("Write_failed", "Could not revoke the map server approval.") + "\n" + e.getMessage(),
          getTitle(), JOptionPane.ERROR_MESSAGE);
    }
  }

  /** Replaces the table with a message when there are no saved approvals to list. */
  private void showEmptyState() {
    if (approvals.getRowCount() == 0) {
      scrollPane.setViewportView(new JLabel(
          text("Empty", "No remembered map servers."), SwingConstants.CENTER));
    }
  }

  /** Resolves dialog text with an English fallback. */
  private static String text(String key, String fallback) {
    return Environment.getI18n().get(MapServerApprovalsDlg.class, key, fallback);
  }
}
