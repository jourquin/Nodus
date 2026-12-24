/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.mappanel.exporters;

import com.bbn.openmap.dataAccess.shape.ShapeConstants;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.omGraphics.OMGraphicList;
import com.bbn.openmap.omGraphics.OMPoint;
import com.bbn.openmap.omGraphics.OMPoly;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.algorithm.PointLocation;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;

/** Converts OpenMap's geographic (not screen) geometry to GeoJSON. */
final class MapExportGeometry {
  enum Type {
    POINT("Point", "marker"),
    LINE("Line", "line"),
    POLYGON("Polygon", "fill");

    final String qgisName;
    final String symbolType;

    Type(String qgisName, String symbolType) {
      this.qgisName = qgisName;
      this.symbolType = symbolType;
    }

    static Type fromShape(int type) throws IOException {
      return switch (type) {
        case ShapeConstants.SHAPE_TYPE_POINT, ShapeConstants.SHAPE_TYPE_POINTZ,
            ShapeConstants.SHAPE_TYPE_POINTM, ShapeConstants.SHAPE_TYPE_MULTIPOINT,
            ShapeConstants.SHAPE_TYPE_MULTIPOINTZ, ShapeConstants.SHAPE_TYPE_MULTIPOINTM -> POINT;
        case ShapeConstants.SHAPE_TYPE_POLYLINE, ShapeConstants.SHAPE_TYPE_POLYLINEZ,
            ShapeConstants.SHAPE_TYPE_POLYLINEM -> LINE;
        case ShapeConstants.SHAPE_TYPE_POLYGON, ShapeConstants.SHAPE_TYPE_POLYGONZ,
            ShapeConstants.SHAPE_TYPE_POLYGONM -> POLYGON;
        default -> throw new IOException("Unsupported shapefile geometry type: " + type);
      };
    }
  }

  private MapExportGeometry() {}

  static Map<String, Object> point(double longitude, double latitude) throws IOException {
    return geometry("Point", coordinates(longitude, latitude));
  }

  static Map<String, Object> convert(OMGraphic graphic, Type type) throws IOException {
    List<OMGraphic> parts = new ArrayList<>();
    collectParts(graphic, parts);
    if (type == Type.POINT) {
      List<List<Double>> points = new ArrayList<>();
      for (OMGraphic part : parts) {
        if (!(part instanceof OMPoint point)) {
          throw new IOException("Expected geographic point");
        }
        points.add(coordinates(point.getLon(), point.getLat()));
      }
      return points.size() == 1
          ? geometry("Point", points.get(0)) : geometry("MultiPoint", points);
    }

    List<List<List<Double>>> lines = new ArrayList<>();
    for (OMGraphic part : parts) {
      if (!(part instanceof OMPoly poly)) {
        throw new IOException("Expected geographic polyline or polygon");
      }
      double[] latLon = poly.getLatLonArray();
      List<List<Double>> line = new ArrayList<>(latLon.length / 2);
      for (int i = 0; i < latLon.length; i += 2) {
        // OMPoly's internal lat/lon array is in radians, in latitude/longitude order.
        line.add(coordinates(Math.toDegrees(latLon[i + 1]), Math.toDegrees(latLon[i])));
      }
      if (type == Type.LINE && line.size() < 2) {
        throw new IOException("Polyline has fewer than two coordinates");
      }
      lines.add(line);
    }
    if (type == Type.LINE) {
      return lines.size() == 1
          ? geometry("LineString", lines.get(0)) : geometry("MultiLineString", lines);
    }
    List<List<List<List<Double>>>> polygons = polygons(lines);
    return polygons.size() == 1
        ? geometry("Polygon", polygons.get(0)) : geometry("MultiPolygon", polygons);
  }

  private static void collectParts(OMGraphic graphic, List<OMGraphic> parts) throws IOException {
    if (graphic instanceof OMGraphicList list) {
      for (OMGraphic part : list) {
        collectParts(part, parts);
      }
    } else {
      parts.add(graphic);
    }
    if (parts.isEmpty()) {
      throw new IOException("Empty geographic feature");
    }
  }

  private static Map<String, Object> geometry(String type, Object coordinates) {
    return Map.of("type", type, "coordinates", coordinates);
  }

  private static List<Double> coordinates(double longitude, double latitude) throws IOException {
    if (!Double.isFinite(longitude) || !Double.isFinite(latitude)) {
      throw new IOException("Invalid geographic coordinate");
    }
    return List.of(longitude, latitude);
  }

  /** ESRI multipart polygons contain a flat list of rings. Reconstruct shells and holes. */
  private static List<List<List<List<Double>>>> polygons(List<List<List<Double>>> lines)
      throws IOException {
    List<Ring> rings = new ArrayList<>();
    for (List<List<Double>> points : lines) {
      if (points.size() < 3) {
        throw new IOException("Polygon ring has fewer than three coordinates");
      }
      if (!points.get(0).equals(points.get(points.size() - 1))) {
        points.add(points.get(0));
      }
      rings.add(new Ring(points));
    }
    rings.sort(Comparator.comparingDouble((Ring ring) -> ring.area).reversed());
    List<List<List<List<Double>>>> polygons = new ArrayList<>();
    for (int i = 0; i < rings.size(); i++) {
      Ring ring = rings.get(i);
      Ring parent = null;
      // The smallest containing ring is the parent. Nesting also handles islands within holes.
      for (int previous = i - 1; previous >= 0; previous--) {
        Ring candidate = rings.get(previous);
        if (candidate.bounds.contains(ring.bounds)
            && PointLocation.isInRing(ring.coordinates[0], candidate.coordinates)) {
          parent = candidate;
          break;
        }
      }
      if (parent == null || parent.depth % 2 != 0) {
        ring.depth = parent == null ? 0 : parent.depth + 1;
        ring.polygon = new ArrayList<>();
        ring.polygon.add(ring.oriented(true));
        polygons.add(ring.polygon);
      } else {
        ring.depth = parent.depth + 1;
        parent.polygon.add(ring.oriented(false));
      }
    }
    return polygons;
  }

  private static final class Ring {
    final List<List<Double>> points;
    final Coordinate[] coordinates;
    final Envelope bounds = new Envelope();
    final double area;
    int depth;
    List<List<List<Double>>> polygon;

    Ring(List<List<Double>> points) {
      this.points = points;
      coordinates = new Coordinate[points.size()];
      for (int i = 0; i < points.size(); i++) {
        coordinates[i] = new Coordinate(points.get(i).get(0), points.get(i).get(1));
        bounds.expandToInclude(coordinates[i]);
      }
      area = org.locationtech.jts.algorithm.Area.ofRing(coordinates);
    }

    List<List<Double>> oriented(boolean counterClockwise) {
      if (Orientation.isCCW(coordinates) != counterClockwise) {
        Collections.reverse(points);
      }
      return points;
    }
  }
}
