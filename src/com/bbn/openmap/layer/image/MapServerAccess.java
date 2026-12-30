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

/**
 * Authorizes HTTP destinations for the remote map layers of one project opening.
 *
 * <p>Decisions are keyed by scheme, host, and effective port. This session caches both approvals
 * and denials. Remembered approvals are looked up by the project's resolved path in the user's
 * preferences. Revoking a saved approval affects subsequent sessions.
 *
 * <p>Requests that need a decision return without contacting the server. A single Swing prompt
 * handles all pending requests for the origin, and approval schedules their retry callbacks.
 */
public final class MapServerAccess {
  /** Connect and read timeout for each HTTP request. */
  private static final int TIMEOUT_MILLIS = 10_000;
  /** Maximum redirects followed for a single request. */
  private static final int MAX_REDIRECTS = 5;

  /** Possible results of a map server approval prompt. */
  enum Choice {
    ALLOW, REMEMBER, SKIP
  }

  /** Directory containing saved approvals, or null for a session-only policy. */
  private final Path home;
  /** Resolved project file used as the key for saved approvals. */
  private final Path project;
  /** Owner of the approval and preference error dialogs. */
  private final Component parent;
  /** Decision callback invoked on the Swing event thread. */
  private final Function<URI, Choice> confirm;
  /** Approvals and denials cached until the project closes. */
  private final Map<URI, Boolean> decisions = new HashMap<>();
  /** Queued origins in prompt order, with duplicate retry callbacks removed. */
  private final Map<URI, Set<Runnable>> pending = new LinkedHashMap<>();
  /** Whether the Swing event queue is already processing pending approvals. */
  private boolean prompting;
  /** Whether the project opening ended and further requests must be refused. */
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

  /** Presents the available approval choices for one origin on the Swing event thread. */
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

  /** Uses a saved approval when available and otherwise asks for a decision. */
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

  /** Attempts to persist an approval and reports a write failure as session-only access. */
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

  /** Returns a cached decision or queues an origin and its retry for the Swing thread. */
  private synchronized boolean approved(URI origin, Runnable retry, URI installedOrigin) {
    if (closed) {
      return false;
    }
    // Keep the installer approval specific to this request, outside the shared origin decisions.
    if (origin.equals(installedOrigin)) {
      return true;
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

  /** Processes the next origin on the Swing thread and runs retries after approval. */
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

  /** Checks origin approval without opening a connection. */
  boolean allows(String address, Runnable retry) throws IOException {
    return approved(origin(parse(address)), retry, null);
  }

  /**
   * Connects to an approved origin and checks each redirect before following it.
   *
   * @param address HTTP or HTTPS request URL
   * @param retry callback scheduled when a pending destination is approved
   * @return the connected response for the caller to disconnect, or null if approval is absent
   * @throws IOException if the URL, redirect chain, or connection fails
   */
  HttpURLConnection open(String address, Runnable retry) throws IOException {
    return open(address, retry, null);
  }

  /** Applies the WMS installer approval and checks every destination in the redirect chain. */
  HttpURLConnection open(String address, Runnable retry, URI installedOrigin) throws IOException {
    URI request = parse(address);
    for (int redirects = 0; ; redirects++) {
      if (!approved(origin(request), retry, installedOrigin)) {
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

  /** Parses a request or redirect location and reports invalid syntax as an I/O failure. */
  private static URI parse(String address) throws IOException {
    try {
      return new URI(address);
    } catch (URISyntaxException e) {
      throw new IOException("Invalid map server URL.");
    }
  }

  /** Validates the HTTP origin and normalizes its host and effective port. */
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
