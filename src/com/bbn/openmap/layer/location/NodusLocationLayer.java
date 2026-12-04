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

package com.bbn.openmap.layer.location;

import com.bbn.openmap.layer.location.NodusLocationHandler.LabelQuery;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.swing.GUIUtils;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.event.MouseEvent;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;

/**
 * The NodusLocationLayer is a LocationLayer that handles the labels for the different
 * NodusEsriLayer (nodes and links) associated to the project.
 *
 * @author Bart Jourquin
 */
public class NodusLocationLayer extends LocationLayer {

  static final long serialVersionUID = 7393919340553905118L;

  /** The active background label reload, or {@code null} while idle. */
  private SwingWorker<Map<NodusLocationHandler, Map<Integer, String>>, Void> labelReload;

  /** Whether another label reload was requested while the current one was running. */
  private boolean reloadRequested;

  /** Default constructor. */
  public NodusLocationLayer() {
    super();
  }

  /**
   * Initializes the location handler with all the nodes and link layers of the project.
   *
   * @param nodeHandlers NodusLocationHandler[]
   * @param linkHandlers NodusLocationHandler[]
   */
  public void addLocationHandler(
      NodusLocationHandler[] nodeHandlers, NodusLocationHandler[] linkHandlers) {

    if (nodeHandlers.length == 0) {
      return;
    }

    int size = nodeHandlers.length + linkHandlers.length;
    int i;

    LocationHandler[] lh = new LocationHandler[size];

    for (i = 0; i < nodeHandlers.length; i++) {
      lh[i] = nodeHandlers[i];
      nodeHandlers[i].setPrettyName(nodeHandlers[i].getTableName());
    }

    int offset = nodeHandlers.length;

    for (i = 0; i < linkHandlers.length; i++) {
      lh[i + offset] = linkHandlers[i];
      linkHandlers[i].setPrettyName(linkHandlers[i].getTableName());
    }

    setLocationHandlers(lh);
  }

  @Override
  public void dispose() {
    reloadRequested = false;
    if (labelReload != null) {
      labelReload.cancel(true);
    }
    setLocationHandlers(new LocationHandler[0]);
    super.dispose();
  }

  /** Refreshes the configured labels from committed project data. */
  public void reloadLabelsFromDatabase() {
    if (!SwingUtilities.isEventDispatchThread()) {
      SwingUtilities.invokeLater(this::reloadLabelsFromDatabase);
      return;
    }
    if (labelReload != null) {
      reloadRequested = true;
      return;
    }
    Map<NodusLocationHandler, LabelQuery> queries = new LinkedHashMap<>();
    for (LocationHandler handler : getLocationHandlers()) {
      if (handler instanceof NodusLocationHandler) {
        NodusLocationHandler nodusHandler = (NodusLocationHandler) handler;
        LabelQuery query = nodusHandler.labelQuery();
        if (query != null) {
          queries.put(nodusHandler, query);
        }
      }
    }
    if (queries.isEmpty()) {
      return;
    }
    NodusLocationHandler first = queries.keySet().iterator().next();
    NodusProject project = first.getEsriLayer().getNodusMapPanel().getNodusProject();
    String url = project.getLocalProperty(NodusC.PROP_JDBC_URL);
    String user = project.getLocalProperty(NodusC.PROP_JDBC_USERNAME);
    String password = project.getLocalProperty(NodusC.PROP_JDBC_PASSWORD);
    labelReload =
        new SwingWorker<Map<NodusLocationHandler, Map<Integer, String>>, Void>() {
          private SQLException queryFailure;

          @Override
          protected Map<NodusLocationHandler, Map<Integer, String>> doInBackground()
              throws Exception {
            Map<NodusLocationHandler, Map<Integer, String>> labels = new LinkedHashMap<>();
            // Read committed data in a separate session, including edits from external clients.
            try (Connection connection = DriverManager.getConnection(url, user, password)) {
              for (Map.Entry<NodusLocationHandler, LabelQuery> entry : queries.entrySet()) {
                if (isCancelled()) {
                  break;
                }
                try {
                  labels.put(entry.getKey(), entry.getValue().read(connection));
                } catch (SQLException failure) {
                  if (queryFailure == null) {
                    queryFailure = failure;
                  } else {
                    queryFailure.addSuppressed(failure);
                  }
                }
              }
            }
            return labels;
          }

          @Override
          protected void done() {
            labelReload = null;
            try {
              if (!isCancelled()) {
                get().forEach((handler, names) -> handler.applyLabels(queries.get(handler), names));
                doPrepare();
                if (queryFailure != null) {
                  reportReloadError(queryFailure);
                }
              }
            } catch (InterruptedException failure) {
              Thread.currentThread().interrupt();
            } catch (ExecutionException failure) {
              reportReloadError(failure.getCause());
            } finally {
              if (reloadRequested) {
                reloadRequested = false;
                reloadLabelsFromDatabase();
              }
            }
          }
        };
    labelReload.execute();
  }

  private void reportReloadError(Throwable error) {
    if (GraphicsEnvironment.isHeadless()) {
      error.printStackTrace();
    } else {
      JOptionPane.showMessageDialog(
          this,
          error.getMessage(),
          i18n.get(NodusLocationLayer.class, "Reload_labels", "Reload labels"),
          JOptionPane.ERROR_MESSAGE);
    }
  }

  /**
   * Returns the original GUI, but limits its display size, as it can contain a long list of layers.
   *
   * @return Component
   */
  @Override
  public Component getGUI() {
    boolean newPalette = box == null;
    Box c = (Box) super.getGUI();
    if (newPalette) {
      JButton reload =
          new JButton(i18n.get(NodusLocationLayer.class, "Reload_labels", "Reload labels"));
      GUIUtils.setToolTip(
          reload,
          NodusLocationLayer.class,
          "reloadButton",
          "Refresh label values and filters from the project database.");
      reload.addActionListener(event -> reloadLabelsFromDatabase());
      JPanel footer = new JPanel(new BorderLayout());
      footer.add(reload, BorderLayout.LINE_START);
      footer.setMaximumSize(new Dimension(Integer.MAX_VALUE, footer.getPreferredSize().height));
      c.add(footer);
    }
    c.setPreferredSize(new Dimension(250, 500));
    return c;
  }

  /**
   * Intercept right-button clicks, as they are intended for the nodes and links layers.
   *
   * @param e MouseEvent
   * @return boolean
   * @hidden
   */
  public boolean mousePressed(MouseEvent e) {

    return false;
  }
}
