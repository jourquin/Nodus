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
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.utils.NodusPreferences;
import java.awt.Component;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

/** Authorizes HTTP destinations for the remote map layers of one project opening. */
public final class MapServerAccess {
  private static final int TIMEOUT_MILLIS = 10_000;
  private static final int MAX_REDIRECTS = 5;

  enum Choice {
    ALLOW, REMEMBER, SKIP
  }

  private final Path home;
  private final Path project;
  private final Component parent;
  private final Function<URI, Choice> confirm;
  private final Map<URI, Boolean> decisions = new HashMap<>();
  private final Map<URI, Set<Runnable>> pending = new LinkedHashMap<>();
  private boolean prompting;
  private boolean closed;

  /**
   * Creates a session that asks about new servers on the Swing event thread.
   *
   * @param parent parent component for the approval dialog
   */
  public MapServerAccess(Component parent) {
    this(parent, null, null);
  }

  /**
   * Creates a session that can reuse and save approvals for the opened project.
   *
   * @param parent parent component for the approval dialog
   * @param home user home directory
   * @param project real project path, or null to offer only session approvals
   */
  public MapServerAccess(Component parent, Path home, Path project) {
    this(parent, home, project, origin -> prompt(parent, origin, project != null && home != null));
  }

  MapServerAccess(Predicate<URI> confirm) {
    this(null, null, null, origin -> confirm.test(origin) ? Choice.ALLOW : Choice.SKIP);
  }

  MapServerAccess(Component parent, Path home, Path project, Function<URI, Choice> confirm) {
    this.parent = parent;
    this.home = home;
    this.project = project;
    this.confirm = confirm;
  }

  private static Choice prompt(Component parent, URI origin, boolean canRemember) {
    if (GraphicsEnvironment.isHeadless()) {
      return Choice.SKIP;
    }
    var i18n = Environment.getI18n();
    String title = i18n.get(MapServerAccess.class, "Title", "Connect to map server?");
    String message = i18n.get(MapServerAccess.class, "Message",
        "Allow this project to request map data from the server below?");
    String allow = i18n.get(MapServerAccess.class, "Allow", "Allow for this opening");
    String skip = i18n.get(MapServerAccess.class, "Skip", "Skip server");
    Object[] options = canRemember
        ? new Object[] {allow, i18n.get(MapServerAccess.class, "Remember",
            "Allow and remember for this project"), skip}
        : new Object[] {allow, skip};
    int selected = JOptionPane.showOptionDialog(parent, message + "\n\n" + origin, title,
        JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, skip);
    if (selected == 0) {
      return Choice.ALLOW;
    }
    return selected == 1 && canRemember ? Choice.REMEMBER : Choice.SKIP;
  }

  private Choice approvalFor(URI origin) {
    if (project != null && home != null) {
      try {
        if (NodusPreferences.isMapServerApproved(home, project, origin.toString())) {
          return Choice.ALLOW;
        }
      } catch (IOException | SecurityException e) {
        // An unreadable preferences file grants no automatic approval.
      }
    }
    return confirm.apply(origin);
  }

  private void remember(URI origin) {
    try {
      NodusPreferences.approveMapServer(home, project, origin.toString());
    } catch (IOException | SecurityException e) {
      var i18n = Environment.getI18n();
      String message = i18n.get(MapServerAccess.class, "Save_failed",
          "Could not save this map server approval. It applies to this opening only.");
      if (GraphicsEnvironment.isHeadless()) {
        System.err.println(message);
      } else {
        JOptionPane.showMessageDialog(parent, message,
            i18n.get(MapServerAccess.class, "Title", "Connect to map server?"),
            JOptionPane.WARNING_MESSAGE);
      }
    }
  }

  private synchronized boolean approved(URI origin, Runnable retry) {
    if (closed) {
      return false;
    }
    Boolean decision = decisions.get(origin);
    if (decision != null) {
      return decision;
    }
    pending.computeIfAbsent(origin, ignored -> new LinkedHashSet<>()).add(retry);
    if (!prompting) {
      prompting = true;
      SwingUtilities.invokeLater(this::askNext);
    }
    return false;
  }

  private void askNext() {
    URI origin;
    synchronized (this) {
      if (closed || pending.isEmpty()) {
        prompting = false;
        return;
      }
      origin = pending.keySet().iterator().next();
    }
    Choice choice = approvalFor(origin);
    boolean allowed = choice != Choice.SKIP;
    List<Runnable> retries = new ArrayList<>();
    synchronized (this) {
      if (closed) {
        return;
      }
      Set<Runnable> waiting = pending.remove(origin);
      decisions.put(origin, allowed);
      if (allowed) {
        retries.addAll(waiting);
      }
    }
    if (choice == Choice.REMEMBER && home != null && project != null) {
      remember(origin);
    }
    SwingUtilities.invokeLater(this::askNext);
    retries.forEach(Runnable::run);
  }

  /** Ends the session and discards queued approval prompts. */
  public synchronized void close() {
    closed = true;
    decisions.clear();
    pending.clear();
  }

  boolean allows(String address, Runnable retry) throws IOException {
    return approved(origin(parse(address)), retry);
  }

  /** Returns a connected response, or null when the destination lacks approval. */
  HttpURLConnection open(String address, Runnable retry) throws IOException {
    URI request = parse(address);
    for (int redirects = 0; ; redirects++) {
      if (!approved(origin(request), retry)) {
        return null;
      }
      HttpURLConnection connection = (HttpURLConnection) request.toURL().openConnection();
      connection.setInstanceFollowRedirects(false);
      connection.setConnectTimeout(TIMEOUT_MILLIS);
      connection.setReadTimeout(TIMEOUT_MILLIS);
      connection.setRequestProperty("User-Agent",
          "Nodus/" + NodusC.VERSION + " (+https://nodus.uclouvain.be)");
      String location;
      try {
        int status = connection.getResponseCode();
        if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308) {
          return connection;
        }
        location = connection.getHeaderField("Location");
      } catch (IOException | RuntimeException e) {
        connection.disconnect();
        throw e;
      }
      connection.disconnect();
      if (redirects == MAX_REDIRECTS || location == null) {
        throw new IOException("Invalid map server redirect.");
      }
      request = request.resolve(parse(location));
    }
  }

  private static URI parse(String address) throws IOException {
    try {
      return new URI(address);
    } catch (URISyntaxException e) {
      throw new IOException("Invalid map server URL.");
    }
  }

  private static URI origin(URI url) throws IOException {
    String scheme = url.getScheme();
    String host = url.getHost();
    int port = url.getPort();
    if (scheme == null || host == null || url.getRawUserInfo() != null
        || port == 0 || port > 65535) {
      throw new IOException("Invalid map server URL.");
    }
    scheme = scheme.toLowerCase(Locale.ROOT);
    if (!scheme.equals("http") && !scheme.equals("https")) {
      throw new IOException("Map servers require HTTP or HTTPS.");
    }
    if (port == -1) {
      port = scheme.equals("https") ? 443 : 80;
    }
    return URI.create(scheme + "://" + host.toLowerCase(Locale.ROOT) + ":" + port);
  }
}
