/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package com.bbn.openmap.layer.shape.jung.gui;

import com.bbn.openmap.layer.shape.jung.JungVirtualLink;
import com.bbn.openmap.layer.shape.jung.JungVirtualNode;
import com.google.common.html.HtmlEscapers;
import edu.uclouvain.core.nodus.project.TransportNames;
import java.util.StringTokenizer;
import java.util.function.Function;

/** Formats hover details for the virtual-network graph. */
final class VirtualNetworkTooltips {
  private final Function<String, String> projectProperty;

  VirtualNetworkTooltips(Function<String, String> projectProperty) {
    this.projectProperty = projectProperty;
  }

  String vertex(String key) {
    StringTokenizer fields = new StringTokenizer(key, ":");
    int node = Integer.parseInt(fields.nextToken());
    int link = Integer.parseInt(fields.nextToken());
    int mode = Integer.parseInt(fields.nextToken());
    int means = Integer.parseInt(fields.nextToken());
    int service = fields.hasMoreTokens() ? Integer.parseInt(fields.nextToken()) : 0;
    return "<html>" + nodeDetails(node, link, mode, means, service, "<br>") + "</html>";
  }

  String edge(JungVirtualLink link) {
    return "<html>From: "
        + endpoint(link.getOriginJungVirtualNode())
        + "<br>To: "
        + endpoint(link.getDestinationJungVirtualNode())
        + "<br>Quantity: "
        + Math.round(link.getQuantity())
        + "<br>Vehicles: "
        + Math.round(link.getVehicles())
        + "<br>Unit cost: "
        + (Double.isNaN(link.getUnitCost()) ? "—" : link.getUnitCost())
        + "</html>";
  }

  private String endpoint(JungVirtualNode node) {
    return nodeDetails(
        node.getNode(), node.getLink(), node.getMode(), node.getMeans(), node.getService(), ", ");
  }

  private String nodeDetails(
      int node, int link, int mode, int means, int service, String separator) {
    String modeName = mode > 0 ? TransportNames.modeName(projectProperty, mode) : "";
    String meansName =
        mode > 0 && means > 0 ? TransportNames.meansName(projectProperty, mode, means) : "";
    return "Node "
        + node
        + separator
        + "Link "
        + link
        + separator
        + "Mode "
        + transportLabel(mode, modeName)
        + separator
        + "Means "
        + transportLabel(means, meansName)
        + (service == 0 ? "" : separator + "Transport service " + service);
  }

  private static String transportLabel(int id, String name) {
    return name.isEmpty()
        ? Integer.toString(id)
        : id + " (" + HtmlEscapers.htmlEscaper().escape(name) + ")";
  }
}
