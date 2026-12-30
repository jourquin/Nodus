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

package com.bbn.openmap.layer.image;

import com.bbn.openmap.Environment;
import com.bbn.openmap.layer.image.MapResponseLimits.Raster;
import com.bbn.openmap.layer.image.capabilities.ICapabilitiesNodeInterface;
import com.bbn.openmap.layer.image.capabilities.WmsCapabilitiesXmlParser;
import com.bbn.openmap.layer.image.gui.WmsLayersChooserDlg;
import com.bbn.openmap.omGraphics.OMGraphicList;
import com.bbn.openmap.omGraphics.OMRaster;
import com.bbn.openmap.proj.Gnomonic;
import com.bbn.openmap.proj.Projection;
import com.bbn.openmap.util.I18n;
import com.bbn.openmap.util.PropUtils;
import edu.uclouvain.core.nodus.swing.GUIUtils;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.util.NoSuchElementException;
import java.util.Properties;
import java.util.StringTokenizer;
import java.util.Vector;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JButton;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.xml.parsers.ParserConfigurationException;
import org.xml.sax.SAXException;

/**
 * The NodusWMSLayer extends the original OpenMap WMSLayer. Its main new feature is to allow the
 * user to interactively select the layers to display in a list obtained from the WMS server by
 * means of a "getcapabilities".
 *
 * <p>Capabilities and map images have separate response limits. The capabilities parser receives
 * the complete bounded document, and image dimensions are checked before the raster is decoded.
 * An oversized response is reported with the layer name. The local network can render
 * independently of this layer.
 *
 * <p>See the WMS specifications and the OpenMap documentation for more details.
 *
 * @author Bart Jourquin
 */
public class NodusWMSLayer extends WMSLayer {

  /** Display a message in a separate thread. */
  class ThreadedDialog extends Thread {

    String msg;

    public ThreadedDialog(String message) {
      super();
      msg = message;
    }

    @Override
    public void run() {
      javax.swing.SwingUtilities.invokeLater(
          () -> JOptionPane.showMessageDialog(null, msg, "WMS", JOptionPane.ERROR_MESSAGE));
    }
  }

  private static I18n i18n = Environment.getI18n();

  private static final long serialVersionUID = 4799752099609388953L;

  /** Connect and read timeout when the layer has no project policy. */
  private static final int HTTP_TIMEOUT_MILLIS = 10_000;

  /** . */
  private boolean capabilitiesAlreadyFetched = false;

  /** Is the server reachable. */
  private boolean isServerReachable;
  /** Shared approval session for project capabilities and image requests. */
  private transient MapServerAccess mapServerAccess;
  /** Installer-approved origin for this WMS layer, when verified by the project loader. */
  private transient URI installedOrigin;
  /** Suppresses further image limit alerts from this layer instance. */
  private final AtomicBoolean mapLimitReported = new AtomicBoolean();
  /** Suppresses further capabilities limit alerts from this layer instance. */
  private final AtomicBoolean capabilitiesLimitReported = new AtomicBoolean();

  /** Whether the map endpoint is discovered through the WMS capabilities document. */
  private boolean discoverCapabilities = true;
  /** Refreshes the layer when a pending server origin is approved. */
  private final transient Runnable retryMap = this::doPrepare;

  /** . */
  private String prefix;

  /** . */
  private Properties properties;

  /** Stores the available layers on the server. */
  private Vector<Object> treeData = null;

  /** Default constructor. */
  public NodusWMSLayer() {
    super();
  }

  /**
   * Routes this companion layer's requests through the project server approvals.
   *
   * @param access map server access for the current project opening
   * @param discover whether to load capabilities before requesting the map
   */
  public void setProjectMapServerAccess(MapServerAccess access, boolean discover) {
    setProjectMapServerAccess(access, discover, null);
  }

  /**
   * Applies the project policy and an optional installer approval scoped to this WMS layer.
   *
   * @param access map server access for the current project opening
   * @param discover whether to load capabilities before requesting the map
   * @param origin installer-approved WMS origin, or null for normal approval checks
   */
  public void setProjectMapServerAccess(MapServerAccess access, boolean discover, URI origin) {
    mapServerAccess = access;
    discoverCapabilities = discover;
    installedOrigin = origin;
  }

  /**
   * Intercepts the original OpenMap method in order to reject Gnomonic projections.
   *
   * @param p Projection
   * @return String
   */
  @Override
  public String createQueryString(Projection p) {

    // We need info about the server
    if (discoverCapabilities && !getCapabilities()) {
      return null;
    }

    String s = super.createQueryString(p);
    // OpenMap always appends '?', even when the advertised endpoint has a query already.
    if (s != null && queryHeader.indexOf('?') >= 0) {
      final String separator = queryHeader.endsWith("?") || queryHeader.endsWith("&") ? "" : "&";
      s = queryHeader + separator + s.substring(queryHeader.length() + 1);
    }

    if (p instanceof Gnomonic) {
      JOptionPane.showMessageDialog(
          null,
          i18n.get(
              NodusWMSLayer.class,
              "No_Gnomonic_projections",
              "WMS query doesn't support Gnomonic projections"),
          i18n.get(NodusWMSLayer.class, "Error", "Error"),
          JOptionPane.ERROR_MESSAGE);

      return null;
    }

    return s;
  }

  @Override
  public OMGraphicList prepare() {
    OMGraphicList graphics = new OMGraphicList();
    Projection projection = getProjection();
    if (projection == null || !isServerReachable) {
      return graphics;
    }
    String request = createQueryString(projection);
    if (request == null) {
      return graphics;
    }
    HttpURLConnection connection = null;
    try {
      connection = openConnection(request, retryMap);
      if (connection != null) {
        BufferedImage image = Raster.WMS.readImage(connection);
        if (image != null) {
          graphics.add(new OMRaster(0, 0, image));
          graphics.generate(projection);
        }
      }
    } catch (MapResponseLimits.LimitExceeded e) {
      MapResponseLimits.report(this, mapLimitReported, e);
    } catch (IOException e) {
      fireRequestMessage("Could not load the WMS map.");
    } finally {
      if (connection != null) {
        connection.disconnect();
      }
    }
    return graphics;
  }

  /**
   * Opens a WMS request through project approval when a session is attached.
   *
   * @param address WMS capabilities or map request URL
   * @param retry callback to run after approval of a pending origin
   * @return the HTTP connection, or null if project approval is absent
   * @throws IOException if the address or connection is invalid
   */
  private HttpURLConnection openConnection(String address, Runnable retry) throws IOException {
    if (mapServerAccess != null) {
      return mapServerAccess.open(address, retry, installedOrigin);
    }
    HttpURLConnection connection = (HttpURLConnection) new java.net.URL(address).openConnection();
    connection.setConnectTimeout(HTTP_TIMEOUT_MILLIS);
    connection.setReadTimeout(HTTP_TIMEOUT_MILLIS);
    return connection;
  }

  @Override
  public void doPrepare() {
    if (isServerReachable) {
      super.doPrepare();
    }
  }

  /**
   * Retrieves the server's capabilities and adopts its advertised GetMap URL after parsing
   * succeeds. When project server approvals apply, the GetMap URL goes through the same origin
   * check as the capabilities URL.
   *
   * @return true when a usable capabilities tree is available
   */
  public boolean getCapabilities() {
    return getCapabilities(retryMap);
  }

  /**
   * Fetches and caches capabilities after both the document and its GetMap binding are usable.
   *
   * @param retry callback to run after approval of a pending origin
   * @return whether a capabilities tree is available
   */
  private boolean getCapabilities(Runnable retry) {
    if (capabilitiesAlreadyFetched) {
      return treeData != null && !treeData.isEmpty();
    }

    if (queryHeader == null || queryHeader.isBlank()) {
      return false;
    }

    String request = createCapabilitiesRequest();
    HttpURLConnection connection = null;

    try {
      connection = openConnection(request, retry);
      if (connection == null) {
        return false;
      }
      if (connection.getContentType() == null) {
        reportConnectionError();
        return false;
      }

      byte[] xml = MapResponseLimits.readCapabilities(connection);
      WmsCapabilitiesXmlParser parser =
          WmsCapabilitiesXmlParser.parse(new ByteArrayInputStream(xml));
      Vector<?> constructedDataTree = parser.getDataTree();
      if (constructedDataTree == null || constructedDataTree.isEmpty()) {
        reportCapabilitiesError(
            i18n.get(
                NodusWMSLayer.class,
                "Error_on_parsing_the_server_description",
                "Error on parsing the server description"));
        return false;
      }
      final ICapabilitiesNodeInterface root =
          (ICapabilitiesNodeInterface) constructedDataTree.firstElement();
      final String mapUrl = root.getLayerInformation().getServerInformation().getGetMapUrl();
      if (mapUrl == null || mapUrl.isBlank()) {
        reportCapabilitiesError(
            i18n.get(
                NodusWMSLayer.class,
                "Could_not_parse_capabilities",
                "Could not parse capabilities"));
        return false;
      }

      // Publish only a complete tree with a usable GET binding.
      treeData = new Vector<>();
      treeData.add(constructedDataTree.firstElement());
      super.wmsServer = mapUrl;
      queryHeader = mapUrl;
      capabilitiesAlreadyFetched = true;
    } catch (ParserConfigurationException | SAXException e) {
      reportCapabilitiesError(i18n.get(
          NodusWMSLayer.class, "Could_not_parse_capabilities", "Could not parse capabilities"));
      return false;
    } catch (MapResponseLimits.LimitExceeded e) {
      MapResponseLimits.report(this, capabilitiesLimitReported, e);
      return false;
    } catch (java.net.MalformedURLException murle) {
      Thread thread =
          new ThreadedDialog("NodusWMSLayer: URL \"" + request + "\" is malformed.");
      thread.start();

      return false;
    } catch (IOException e) {
      reportConnectionError();
      return false;
    } finally {
      if (connection != null) {
        connection.disconnect();
      }
    }

    return true;
  }

  /** Appends the WMS request and vendor parameters to the configured endpoint's existing query. */
  private String createCapabilitiesRequest() {
    StringBuilder request = new StringBuilder(queryHeader);
    if (queryHeader.indexOf('?') < 0) {
      request.append('?');
    } else if (!queryHeader.endsWith("?") && !queryHeader.endsWith("&")) {
      request.append('&');
    }

    request.append("SERVICE=WMS&REQUEST=GetCapabilities").append("&version=").append(wmsVersion);

    if (vendorSpecificNames != null && vendorSpecificValues != null) {
      StringTokenizer names = new StringTokenizer(vendorSpecificNames, ",");
      StringTokenizer values = new StringTokenizer(vendorSpecificValues, ",");
      while (names.hasMoreTokens()) {
        try {
          String name = names.nextToken();
          String value = values.nextToken();
          request.append('&')
              .append(URLEncoder.encode(name.trim(), StandardCharsets.UTF_8))
              .append('=')
              .append(URLEncoder.encode(value.trim(), StandardCharsets.UTF_8));
        } catch (NoSuchElementException e) {
          e.printStackTrace();
        }
      }
    }
    return request.toString();
  }

  /** Schedules the localized WMS connection error on the Swing event thread. */
  private void reportConnectionError() {
    Thread thread =
        new ThreadedDialog(
            MessageFormat.format(
                i18n.get(
                    NodusWMSLayer.class,
                    "Couldn_t_connect_to",
                    "{0}: \n\nCouldn''t connect to {1}"),
                getName(),
                getServerName()));
    thread.start();
  }

  /**
   * Presents a capabilities parsing error without blocking the requesting thread.
   *
   * @param message error message to display
   */
  protected void reportCapabilitiesError(String message) {
    new ThreadedDialog(message).start();
  }

  /**
   * Adds a "Choose layers" button to the original OpenMap WMSLayer getGUI().
   *
   * @return Component
   */
  @Override
  public java.awt.Component getGUI() {

    if (!isServerReachable) {
      return null;
    }

    final JPanel panel = (JPanel) super.getGUI();

    // Add a new button to existent panel
    JButton layersButton =
        new JButton(i18n.get(NodusWMSLayer.class, "Choose_layers", "Choose layers"));
    GUIUtils.setToolTip(
        layersButton,
        NodusWMSLayer.class,
        "layersButton",
        "Choose which layers from the WMS server are displayed.");

    final NodusWMSLayer _this = this;
    Runnable retryChooser = () -> layersButton.doClick(0);
    layersButton.addActionListener(
        new ActionListener() {
          @Override
          public void actionPerformed(ActionEvent ae) {
            // Fetch layers on server
            Cursor oldCursor = panel.getCursor();
            panel.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
            boolean ok = getCapabilities(retryChooser);
            panel.setCursor(oldCursor);
            if (ok) {
              WmsLayersChooserDlg dlg = new WmsLayersChooserDlg(_this);
              // Hide the GUI
              Component c = panel.getParent();
              while (c != null) {
                c.setVisible(false);
                c = c.getParent();
              }
              dlg.setVisible(true);
            }
          }
        });

    panel.add(layersButton);
    return panel;
  }

  /**
   * Returns the prefix used for the layer in the properties.
   *
   * @return String
   */
  public String getPrefix() {
    return prefix;
  }

  /**
   * Returns the properties.
   *
   * @return Properties
   */
  public Properties getProperties() {
    return properties;
  }

  /**
   * Returns the information tree relative to the fetched capabilities (list of layers and
   * associated information).
   *
   * @return Vector
   */
  public Vector<Object> getTreeData() {
    return treeData;
  }

  /**
   * Intercepts the original setProperties() in order to have access to the properties to store the
   * available and selected WMS layers.
   *
   * @param prefix String
   * @param p Properties
   */
  @Override
  public void setProperties(String prefix, Properties p) {
    properties = p;
    this.prefix = PropUtils.getScopedPropertyPrefix(prefix);
    capabilitiesAlreadyFetched = false;
    treeData = null;

    // Just to avoid ugly java message during reprojections
    p.setProperty(this.prefix + "interruptable", "false");

    // Test if server is reachable
    String key =
        p.getProperty(PropUtils.getScopedPropertyPrefix(prefix) + WMSLayer.WMSServerProperty, null);
    if (key == null || key.isBlank()) {
      isServerReachable = false;
    } else {
      isServerReachable = mapServerAccess != null || NetUtils.pingHost(key);
    }

    super.setProperties(prefix, p);
  }

  /**
   * Updates the display, using the information stored in the properties.
   *
   * @param p Properties
   */
  public void updateLayer(Properties p) {
    layers = p.getProperty(prefix + WMSLayer.LayersProperty);
    doPrepare();
  }
}
