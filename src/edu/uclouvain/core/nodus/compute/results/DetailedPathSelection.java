/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.compute.results;

import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import java.util.List;
import java.util.Set;

/** Identifies the saved routes used by the current detailed-path display. */
public final class DetailedPathSelection {
  private final int scenario;
  // Null means the map query did not identify its saved routes.
  private final Set<Integer> pathIds;

  DetailedPathSelection(int scenario, Set<Integer> pathIds) {
    this.scenario = scenario;
    this.pathIds = pathIds == null ? null : Set.copyOf(pathIds);
  }

  /**
   * Identifies the scenario that produced the displayed routes.
   *
   * @return the scenario number
   */
  public int getScenario() {
    return scenario;
  }

  /**
   * Returns the current scenario's displayed detailed path, if present.
   *
   * @param panel the map panel whose displayed selection is queried
   * @return the detailed-path selection for the open project's current scenario, or {@code null}
   *     if none is displayed
   */
  public static DetailedPathSelection displayedOn(NodusMapPanel panel) {
    DetailedPathSelection selection =
        (DetailedPathSelection) panel.getClientProperty(DetailedPathSelection.class);
    NodusProject project = panel.getNodusProject();
    return selection != null
            && project != null
            && project.isOpen()
            && selection.scenario == project.getLocalProperty(NodusC.PROP_SCENARIO, 0)
        ? selection
        : null;
  }

  /**
   * Clears the path context when the map stops displaying its link results.
   *
   * @param panel the map panel whose detailed-path selection is cleared
   */
  public static void clear(NodusMapPanel panel) {
    panel.putClientProperty(DetailedPathSelection.class, null);
  }

  void displayOn(NodusMapPanel panel) {
    panel.putClientProperty(DetailedPathSelection.class, this);
  }

  Set<Integer> pathIds() {
    return pathIds;
  }

  static String pathTable(NodusProject project, int scenario, String suffix) {
    String prefix =
        project.getLocalProperty(
            NodusC.PROP_PATH_TABLE_PREFIX, project.getLocalProperty(NodusC.PROP_PROJECT_DOTNAME));
    return prefix + scenario + suffix;
  }

  private static String projection(String detail, boolean quoted) {
    return "SELECT ABS("
        + detail
        + "."
        + identifier(NodusC.DBF_LINK, quoted)
        + ") AS "
        + NodusC.DBF_LINK
        + ", "
        + field(NodusC.DBF_QUANTITY)
        + ", "
        + field(NodusC.DBF_GROUP)
        + ", "
        + field(NodusC.DBF_MODE)
        + ", "
        + field(NodusC.DBF_MEANS);
  }

  private static String pathJoin(String header, String detail, boolean quoted) {
    String pathIndex = identifier(NodusC.DBF_PATH_INDEX, quoted);
    return " FROM "
        + header
        + " INNER JOIN "
        + detail
        + " ON "
        + header
        + "."
        + pathIndex
        + " = "
        + detail
        + "."
        + pathIndex;
  }

  /**
   * Builds the Results dialog's editable query for selecting routes.
   *
   * @param project the project that owns the saved route tables
   * @param scenario the scenario whose routes are queried
   * @return the SQL template with placeholders for the route filters
   */
  public static String defaultQuery(NodusProject project, int scenario) {
    String header = pathTable(project, scenario, NodusC.SUFFIX_HEADER);
    String detail = pathTable(project, scenario, NodusC.SUFFIX_DETAIL);
    String time =
        JDBCUtils.hasSeveralValues(header, NodusC.DBF_TIME)
            ? " AND " + field(NodusC.DBF_TIME) + " = ???"
            : "";
    return queryPrefix(header, detail, true, true)
        + field(NodusC.DBF_GROUP)
        + " = ??"
        + " AND "
        + field(NodusC.DBF_ORIGIN)
        + " = ???"
        + " AND "
        + field(NodusC.DBF_DESTINATION)
        + " = ???"
        + time;
  }

  /** Upgrades saved generated queries while retaining their row filters. */
  static String withPathIndex(NodusProject project, int scenario, String query) {
    String header = pathTable(project, scenario, NodusC.SUFFIX_HEADER);
    String detail = pathTable(project, scenario, NodusC.SUFFIX_DETAIL);
    String sql = query.stripLeading();
    for (String legacy :
        List.of(
            queryPrefix(header, detail, false, false),
            queryPrefix(header, detail, false, true),
            queryPrefix(header, detail, true, false))) {
      if (sql.regionMatches(true, 0, legacy, 0, legacy.length())
          && ResultQueries.hasRowwiseProjection(sql.substring(legacy.length()))) {
        return queryPrefix(header, detail, true, true) + sql.substring(legacy.length());
      }
    }
    return query;
  }

  private static String queryPrefix(String header, String detail, boolean quoted, boolean pathId) {
    String headerName = identifier(header, quoted);
    String detailName = identifier(detail, quoted);
    return projection(detailName, quoted)
        + (pathId ? ", " + detailName + "." + identifier(NodusC.DBF_PATH_INDEX, quoted) : "")
        + pathJoin(headerName, detailName, quoted)
        + " WHERE ";
  }

  private static String identifier(String name, boolean quoted) {
    return quoted ? field(name) : JDBCUtils.getCompliantIdentifier(name);
  }

  static String field(String field) {
    return JDBCUtils.getQuotedCompliantIdentifier(field);
  }
}
