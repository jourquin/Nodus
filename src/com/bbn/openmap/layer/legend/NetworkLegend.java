/*
 * Copyright (c) 2026-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package com.bbn.openmap.layer.legend;

import com.bbn.openmap.Environment;
import com.bbn.openmap.layer.legend.ResultMapDecoration.NetworkEntry;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.layer.shape.NodusEsriLayer.LegendSymbol;
import edu.uclouvain.core.nodus.project.TransportNames;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Describes the symbols of the visible base network layers. */
final class NetworkLegend {
  record Grouping(boolean linksByMode, boolean nodesBySymbol) {
    static final Grouping BY_LAYER = new Grouping(false, false);
  }

  private final NodusEsriLayer[] links;
  private final NodusEsriLayer[] nodes;
  private final Properties projectProperties;
  private final IntFunction<String> nodeStyleName;

  NetworkLegend(
      NodusEsriLayer[] links,
      NodusEsriLayer[] nodes,
      Properties projectProperties,
      IntFunction<String> nodeStyleName) {
    this.links = links.clone();
    this.nodes = nodes.clone();
    this.projectProperties = projectProperties;
    this.nodeStyleName = nodeStyleName;
  }

  List<NodusEsriLayer> layers() {
    return Stream.concat(Stream.of(links), Stream.of(nodes)).filter(Objects::nonNull).toList();
  }

  List<NetworkEntry> entries(
      boolean detailed, Predicate<NodusEsriLayer> included, Grouping grouping) {
    List<NodusEsriLayer> visibleLinks = visibleLayers(links, included);
    List<NodusEsriLayer> visibleNodes = visibleLayers(nodes, included);
    List<NetworkEntry> entries = new ArrayList<>();
    if (grouping.linksByMode()) {
      addModeEntries(entries, visibleLinks);
    } else {
      addLayerEntries(entries, visibleLinks, true, detailed);
    }
    if (grouping.nodesBySymbol()) {
      addSymbolEntries(entries, visibleNodes);
    } else {
      addLayerEntries(entries, visibleNodes, false, detailed);
    }
    return entries;
  }

  private static List<NodusEsriLayer> visibleLayers(
      NodusEsriLayer[] layers,
      Predicate<NodusEsriLayer> included) {
    return Stream.of(layers)
        .filter(Objects::nonNull)
        .filter(NodusEsriLayer::isVisible)
        .filter(included)
        .toList();
  }

  boolean hasLinks() {
    return Stream.of(links).anyMatch(Objects::nonNull);
  }

  boolean hasNodes() {
    return Stream.of(nodes).anyMatch(Objects::nonNull);
  }

  private void addModeEntries(List<NetworkEntry> entries, List<NodusEsriLayer> layers) {
    Map<Integer, Set<LegendSymbol>> byMode = new TreeMap<>();
    Set<LegendSymbol> unspecified = new LinkedHashSet<>();
    for (NodusEsriLayer layer : layers) {
      for (Map.Entry<LegendSymbol, List<Integer>> entry : layer.getLegendSymbols().entrySet()) {
        if (entry.getValue().isEmpty()) {
          unspecified.add(entry.getKey());
        }
        for (int id : entry.getValue()) {
          byMode.computeIfAbsent(id, ignored -> new LinkedHashSet<>()).add(entry.getKey());
        }
      }
    }
    byMode.forEach(
        (mode, symbols) -> entries.add(new NetworkEntry(modeName(mode), List.copyOf(symbols))));
    if (!unspecified.isEmpty()) {
      String label =
          Environment.getI18n().get(NetworkLegend.class, "Unspecified_mode", "Unspecified mode");
      entries.add(new NetworkEntry(label, List.copyOf(unspecified)));
    }
  }

  private static void addSymbolEntries(List<NetworkEntry> entries, List<NodusEsriLayer> layers) {
    Map<LegendSymbol, Set<String>> bySymbol = new LinkedHashMap<>();
    for (NodusEsriLayer layer : layers) {
      for (LegendSymbol symbol : layer.getLegendSymbols().keySet()) {
        bySymbol.computeIfAbsent(symbol, ignored -> new LinkedHashSet<>()).add(displayName(layer));
      }
    }
    bySymbol.forEach(
        (symbol, names) -> entries.add(new NetworkEntry(String.join(", ", names), symbol)));
  }

  private void addLayerEntries(
      List<NetworkEntry> entries, List<NodusEsriLayer> layers, boolean link, boolean detailed) {
    for (NodusEsriLayer layer : layers) {
      Map<LegendSymbol, List<Integer>> symbols = layer.getLegendSymbols();
      boolean showNodeStyle = !link && detailed && layer.getStyleRendering() && symbols.size() > 1;
      for (Map.Entry<LegendSymbol, List<Integer>> entry : symbols.entrySet()) {
        List<Integer> ids = entry.getValue();
        String label = displayName(layer);
        if (link && !ids.isEmpty()) {
          String names =
              ids.stream().map(this::modeName).distinct().collect(Collectors.joining(", "));
          label += " (" + names + ")";
        } else if (showNodeStyle && ids.size() == 1) {
          String style = nodeStyleName.apply(ids.get(0));
          if (style != null && !style.isBlank()) {
            label += " (" + style.strip() + ")";
          }
        }
        entries.add(new NetworkEntry(label, entry.getKey()));
      }
    }
  }

  static String displayName(NodusEsriLayer layer) {
    String name = layer.getName();
    return name == null || name.isBlank() ? Objects.toString(layer.getTableName(), "") : name;
  }

  private String modeName(int mode) {
    String id = Integer.toString(mode);
    String name = TransportNames.modeName(projectProperties::getProperty, mode);
    return name.isEmpty() ? id : name;
  }
}
