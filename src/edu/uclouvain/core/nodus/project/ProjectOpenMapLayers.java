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

package edu.uclouvain.core.nodus.project;

import com.bbn.openmap.Environment;
import com.bbn.openmap.Layer;
import com.bbn.openmap.LayerHandler;
import com.bbn.openmap.dataAccess.mapTile.GoogleMapTileFactory;
import com.bbn.openmap.dataAccess.mapTile.MapTileFactory;
import com.bbn.openmap.dataAccess.mapTile.ServerMapTileFactory;
import com.bbn.openmap.dataAccess.mapTile.StandardMapTileFactory;
import com.bbn.openmap.layer.OMGraphicHandlerLayer;
import com.bbn.openmap.layer.image.MapServerAccess;
import com.bbn.openmap.layer.image.MapTileLayer;
import com.bbn.openmap.layer.image.NodusMapTileLayer;
import com.bbn.openmap.layer.image.NodusWMSLayer;
import com.bbn.openmap.layer.image.ProjectTileFactories;
import com.bbn.openmap.layer.image.WMSLayer;
import com.bbn.openmap.layer.legend.LegendLayer;
import com.bbn.openmap.util.I18n;
import com.bbn.openmap.util.PropUtils;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.utils.CheckForOM5;
import java.awt.Component;
import java.awt.GraphicsEnvironment;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.logging.Logger;
import javax.swing.JOptionPane;

/**
 * Loads optional layers from a companion OpenMap file using per-layer properties.
 *
 * <p>Layer classes are checked before initialization. Component classes, including tile factories
 * and nested policies, are checked against the list for their option. Project tile factories use
 * the tile root as a data location, so the checked layer configuration stays in effect.
 *
 * <p>The loader attaches a shared map server approval session before applying visibility. It trims
 * whitespace from URL tile roots before selecting the factory.
 *
 * <p>On close, the project saves visibility and selected display options under the layer's marker
 * in its local settings. The layer configuration is kept separate from runtime project settings.
 */
final class ProjectOpenMapLayers {
  private static final String LOCAL_PREFIX = "openmap.layer.";
  private static final String EXTRA_LAYER_CLASSES = "nodus.openmap.layerClasses";
  private static final String TILE_PACKAGE = "com.bbn.openmap.dataAccess.mapTile.";
  private static final String POLICY_PACKAGE = "com.bbn.openmap.layer.policy.";
  private static final String TRANSFORM_PACKAGE = "com.bbn.openmap.proj.coords.";
  private static final Set<String> LAYER_CLASSES = Set.of(
      "com.bbn.openmap.layer.shape.ShapeLayer", "com.bbn.openmap.layer.shape.BufferedShapeLayer",
      "com.bbn.openmap.layer.shape.EsriLayer", "com.bbn.openmap.layer.shape.FastEsriLayer",
      "com.bbn.openmap.layer.shape.NodusEsriLayer",
      "com.bbn.openmap.layer.image.MapTileLayer", "com.bbn.openmap.layer.image.NodusMapTileLayer",
      "com.bbn.openmap.layer.image.NodusGoogleTileLayer",
      "com.bbn.openmap.layer.image.WMSLayer", "com.bbn.openmap.layer.image.NodusWMSLayer");
  private static final Map<String, Set<String>> COMPONENT_CLASSES = Map.of(
      "transform", classNames(TRANSFORM_PACKAGE, "LatLonGCT", "UTMGCT", "MercatorUVGCT",
          "MercatorMeterGCT", "LambertConformalGCT"),
      "mapTileTransform", classNames(TILE_PACKAGE, "OSMMapTileCoordinateTransform",
          "TMSMapTileCoordinateTransform"),
      "emptyTileHandler", classNames(TILE_PACKAGE, "SimpleEmptyTileHandler",
          "ShpFileEmptyTileHandler", "WholeWorldTileHandler"),
      "zoomLevelInfo", classNames(TILE_PACKAGE, "ZoomLevelInfo"),
      "tileImagePreparer", classNames(TILE_PACKAGE, "StandardImagePreparer",
          "GreyscaleImagePreparer"));
  private static final Map<String, Set<String>> POLICIES = Map.of(
      "projectionChangePolicy", classNames(POLICY_PACKAGE, "StandardPCPolicy", "ListResetPCPolicy",
          "NullProjectionChangePolicy"),
      "renderPolicy", classNames(POLICY_PACKAGE, "StandardRenderPolicy",
          "FullProjectionRenderPolicy", "BufferedImageRenderPolicy", "PanningImageRenderPolicy",
          "RenderingHintsRenderPolicy", "ShadowRenderPolicy"));
  private static final Map<String, Class<? extends MapTileFactory>> TILE_FACTORIES = Map.of(
      TILE_PACKAGE + "StandardMapTileFactory", ProjectTileFactories.Standard.class,
      TILE_PACKAGE + "ServerMapTileFactory", ProjectTileFactories.Server.class,
      TILE_PACKAGE + "GoogleMapTileFactory", ProjectTileFactories.Google.class,
      TILE_PACKAGE + "DebugMapTileFactory", ProjectTileFactories.Debug.class,
      ProjectTileFactories.Standard.class.getName(), ProjectTileFactories.Standard.class,
      ProjectTileFactories.Server.class.getName(), ProjectTileFactories.Server.class,
      ProjectTileFactories.Google.class.getName(), ProjectTileFactories.Google.class,
      ProjectTileFactories.Debug.class.getName(), ProjectTileFactories.Debug.class);
  private static final List<String> DISPLAY_SETTINGS = List.of(
      OMGraphicHandlerLayer.TransparencyProperty, WMSLayer.LayersProperty,
      GoogleMapTileFactory.MAPTYPE_PROPERTY);

  private final Map<String, LoadedLayer> layers = new LinkedHashMap<>();
  /** Approval session shared by the WMS and server tile layers of this project opening. */
  private MapServerAccess serverAccess;

  private record LoadedLayer(Layer layer, Properties properties) {}

  void add(Properties source, Properties local, LayerHandler handler, Component parent,
      Path preferencesHome, Path projectFile, boolean installedDemoMap) {
    if (serverAccess == null) {
      serverAccess = new MapServerAccess(parent, preferencesHome, projectFile);
    }
    List<String> markers =
        PropUtils.parseSpacedMarkers(source.getProperty(NodusC.PROP_OPENMAP_LAYERS));
    List<String> startup =
        PropUtils.parseSpacedMarkers(source.getProperty(NodusC.PROP_OPENMAP_STARTUPLAYERS));
    String projectPath = local.getProperty(NodusC.PROP_PROJECT_DOTPATH);
    Path directory = projectPath == null || projectPath.isBlank() ? null : Path.of(projectPath);
    List<String> warnings = new ArrayList<>();
    List<String> extraClasses =
        Arrays.asList(System.getProperty(EXTRA_LAYER_CLASSES, "").split("[,\\s]+"));
    for (String marker : new LinkedHashSet<>(markers)) {
      String prefix = PropUtils.getScopedPropertyPrefix(marker);
      Properties options = layerOptions(source, prefix, directory);
      boolean visible = startup.contains(marker);
      if (LegendLayer.migrateLegacyLayer(marker, visible, options, local)) {
        continue;
      }
      String name = options.getProperty(prefix + "class", "");
      if (name.equals("com.bbn.openmap.layer.image.GoogleTileLayer")) {
        name = "com.bbn.openmap.layer.image.NodusGoogleTileLayer";
      }
      if (name.isBlank() || (!LAYER_CLASSES.contains(name) && !extraClasses.contains(name))) {
        warnings.add(message("OpenMap_layer_skipped",
            "Skipped unsupported map layer {0}.", marker));
        continue;
      }
      restrictComponents(source, prefix, options, warnings);
      restoreDisplaySettings(prefix, options, local);
      restrictLocalResources(options, warnings);
      try {
        // Check the type before initialization, even for an explicitly enabled local extension.
        Class<? extends Layer> layerType = Class.forName(name, false, getClass().getClassLoader())
            .asSubclass(Layer.class);
        if (MapTileLayer.class.isAssignableFrom(layerType)) {
          restrictTileOptions(prefix, options, warnings);
        }
        Layer layer = layerType == WMSLayer.class
            ? new NodusWMSLayer() : layerType.getConstructor().newInstance();
        if (layer instanceof NodusWMSLayer wms) {
          boolean bundledWms = installedDemoMap && marker.equals("WMS")
              && InstalledDemo.WMS_ENDPOINT.equals(
                  options.getProperty(prefix + WMSLayer.WMSServerProperty));
          wms.setProjectMapServerAccess(serverAccess, layerType != WMSLayer.class,
              bundledWms ? InstalledDemo.WMS_ORIGIN : null);
        }
        if (layer instanceof NodusMapTileLayer tiles) {
          tiles.useProjectMapServerAccess();
        }
        layer.setProperties(marker, options);
        if (layer instanceof MapTileLayer tiles) {
          ProjectTileFactories.useServerAccess(tiles, serverAccess);
        }
        layer.setAddAsBackground(true);
        layer.setVisible(Boolean.parseBoolean(local.getProperty(
            LOCAL_PREFIX + prefix + "visible", Boolean.toString(visible))));
        handler.addLayer(layer);
        layers.put(marker, new LoadedLayer(layer, options));
      } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
        warnings.add(message("OpenMap_layer_failed", "Could not load map layer {0}.", marker));
      }
    }
    handler.setLayers();
    if (!warnings.isEmpty()) {
      String message = String.join("\n", warnings);
      Logger.getLogger(ProjectOpenMapLayers.class.getName()).warning(message);
      // Avoid creating a modal dialog for a detached map panel without a visible project window.
      if (!GraphicsEnvironment.isHeadless() && parent != null && parent.isShowing()) {
        JOptionPane.showMessageDialog(parent, message, NodusC.APPNAME, JOptionPane.WARNING_MESSAGE);
      }
    }
  }

  private static Properties layerOptions(Properties source, String prefix, Path directory) {
    Properties options = new Properties();
    for (String key : source.stringPropertyNames()) {
      if (key.startsWith(prefix) && (!key.endsWith(".class") || key.equals(prefix + "class"))) {
        String value = source.getProperty(key);
        if (directory != null && value.startsWith("./")) {
          value = directory.resolve(value.substring(2)).toAbsolutePath().normalize().toString();
        }
        options.setProperty(key, value);
      }
    }
    CheckForOM5.upgradeApiNames(options);
    String layerClass = options.getProperty(prefix + "class");
    if (layerClass != null) {
      options.setProperty(prefix + "class", layerClass.trim());
    }
    return options;
  }

  private static void restrictComponents(
      Properties source, String prefix, Properties options, List<String> warnings) {
    COMPONENT_CLASSES.forEach((suffix, allowed) -> {
      String key = prefix + suffix;
      if (options.containsKey(key) && !allowed.contains(options.getProperty(key).trim())) {
        ignoreOption(options, key, warnings);
      }
    });
    POLICIES.forEach((suffix, allowed) -> {
      String key = prefix + suffix;
      String policy = options.getProperty(key);
      if (policy != null) {
        String classKey = prefix + policy + ".class";
        String name = source.getProperty(classKey, "").trim();
        if (allowed.contains(name)) {
          options.setProperty(classKey, name);
        } else {
          ignoreOption(options, key, warnings);
        }
      }
    });
  }

  /**
   * Normalizes the tile root, selects its project factory, and checks cache and file options.
   *
   * @param prefix layer marker and its trailing property separator
   * @param options scoped properties to validate and update
   * @param warnings messages for unsupported options ignored by the loader
   */
  private static void restrictTileOptions(
      String prefix, Properties options, List<String> warnings) {
    String rootKey = prefix + StandardMapTileFactory.ROOT_DIR_PROPERTY;
    String root = options.getProperty(rootKey);
    if (isUrl(root)) {
      // Properties.load keeps trailing whitespace, which is invalid in an HTTP request URI.
      root = root.strip();
      options.setProperty(rootKey, root);
    }
    if (root != null && root.regionMatches(true, 0, "file:", 0, 5)) {
      keepLocalResource(options, rootKey, warnings);
      root = options.getProperty(rootKey);
    }
    if (root != null && root.toLowerCase(Locale.ROOT).endsWith(".jar")) {
      ignoreOption(options, rootKey, warnings);
    }
    String factoryKey = prefix + MapTileLayer.TILE_FACTORY_CLASS_PROPERTY;
    String requested = options.getProperty(factoryKey, "").trim();
    Class<? extends MapTileFactory> factory = TILE_FACTORIES.get(requested);
    if (factory == null) {
      if (!requested.isEmpty()) {
        ignoreOption(options, factoryKey, warnings);
      }
      factory = ProjectTileFactories.Standard.class;
    }
    // Older projects can name StandardMapTileFactory for an HTTP tile template.
    if (factory == ProjectTileFactories.Standard.class
        && isUrl(options.getProperty(rootKey))) {
      factory = ProjectTileFactories.Server.class;
    }
    options.setProperty(factoryKey, factory.getName());

    // Let tile layers choose their cache root. Only a simple cache name can come from the file.
    String localCacheKey = prefix + ServerMapTileFactory.LOCAL_CACHE_ROOT_DIR_PROPERTY;
    if (options.containsKey(localCacheKey)) {
      ignoreOption(options, localCacheKey, warnings);
    }
    String cacheKey = prefix + "cacheDirName";
    String cacheName = options.getProperty(cacheKey);
    if (cacheName != null && !cacheName.matches("[A-Za-z0-9_-][A-Za-z0-9_.-]*")) {
      ignoreOption(options, cacheKey, warnings);
    }
    String extensionKey = prefix + StandardMapTileFactory.FILE_EXT_PROPERTY;
    String extension = options.getProperty(extensionKey);
    if (extension != null && !extension.matches("\\.?[A-Za-z0-9]+")) {
      ignoreOption(options, extensionKey, warnings);
    }
  }

  /** Enforces local paths for supporting files such as shapefiles and fill patterns. */
  private static void restrictLocalResources(Properties options, List<String> warnings) {
    for (String key : options.stringPropertyNames()) {
      if (key.endsWith(".fillPattern") || key.endsWith(".shpFile")
          || key.endsWith(".parentJarName") || key.endsWith(".rootDirPath")) {
        keepLocalResource(options, key, warnings);
      }
    }
  }

  /** Converts a file URI to a local path and removes remote or invalid resource options. */
  private static void keepLocalResource(Properties options, String key, List<String> warnings) {
    String value = options.getProperty(key);
    if (value.regionMatches(true, 0, "file:", 0, 5)) {
      try {
        value = Path.of(URI.create(value)).toString();
        options.setProperty(key, value);
      } catch (IllegalArgumentException ex) {
        ignoreOption(options, key, warnings);
        return;
      }
    }
    if (value.startsWith("//") || value.startsWith("\\\\") || isUrl(value)) {
      ignoreOption(options, key, warnings);
    }
  }

  /** Recognizes URL roots with surrounding whitespace before transport validation. */
  private static boolean isUrl(String root) {
    if (root == null) {
      return false;
    }
    try {
      new URL(root.strip());
      return true;
    } catch (MalformedURLException e) {
      return false;
    }
  }

  private static void ignoreOption(Properties options, String key, List<String> warnings) {
    options.remove(key);
    warnings.add(message("OpenMap_option_ignored", "Ignored unsupported map option {0}.", key));
  }

  private static void restoreDisplaySettings(
      String prefix, Properties options, Properties local) {
    for (String setting : DISPLAY_SETTINGS) {
      String key = prefix + setting;
      String saved = local.getProperty(LOCAL_PREFIX + key);
      if (saved == null && !options.containsKey(key)) {
        saved = local.getProperty(key);
      }
      if (saved != null) {
        options.setProperty(key, saved);
      }
    }
  }

  void saveDisplaySettings(Properties local) {
    layers.forEach((marker, loaded) -> {
      String prefix = PropUtils.getScopedPropertyPrefix(marker);
      local.setProperty(
          LOCAL_PREFIX + prefix + "visible", Boolean.toString(loaded.layer.isVisible()));
      for (String setting : DISPLAY_SETTINGS) {
        String key = prefix + setting;
        String value = loaded.properties.getProperty(key);
        if (value != null) {
          local.setProperty(LOCAL_PREFIX + key, value);
        }
      }
    });
  }

  void clear() {
    if (serverAccess != null) {
      serverAccess.close();
      serverAccess = null;
    }
    layers.clear();
  }

  private static Set<String> classNames(String prefix, String... names) {
    return Set.copyOf(Arrays.stream(names).map(name -> prefix + name).toList());
  }

  private static String message(String key, String fallback, String value) {
    I18n i18n = Environment.getI18n();
    return MessageFormat.format(i18n.get(NodusProject.class, key, fallback), value);
  }
}
