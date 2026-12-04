/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.compute.results;

import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusMapPanel;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.database.JDBCUtils;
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

  public int getScenario() {
    return scenario;
  }

  /** Returns the current scenario's displayed detailed path, if present. */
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

  /** Clears the path context when the map stops displaying its link results. */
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

  private static String projection(String detail) {
    return "SELECT ABS("
        + detail
        + "."
        + JDBCUtils.getCompliantIdentifier(NodusC.DBF_LINK)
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

  private static String pathIndexColumn(String detail) {
    return ", " + detail + "." + JDBCUtils.getCompliantIdentifier(NodusC.DBF_PATH_INDEX);
  }

  private static String pathJoin(String header, String detail) {
    String pathIndex = JDBCUtils.getCompliantIdentifier(NodusC.DBF_PATH_INDEX);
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

  /** Builds the Results dialog's editable query for selecting routes. */
  public static String defaultQuery(NodusProject project, int scenario) {
    String header =
        JDBCUtils.getCompliantIdentifier(pathTable(project, scenario, NodusC.SUFFIX_HEADER));
    String detail =
        JDBCUtils.getCompliantIdentifier(pathTable(project, scenario, NodusC.SUFFIX_DETAIL));
    String time =
        JDBCUtils.hasSeveralValues(header, NodusC.DBF_TIME)
            ? " AND " + field(NodusC.DBF_TIME) + " = ???"
            : "";
    return projection(detail)
        + pathIndexColumn(detail)
        + pathJoin(header, detail)
        + " WHERE "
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

  /** Retains the filters of a saved query generated before the path ID was projected. */
  static String withPathIndex(NodusProject project, int scenario, String query) {
    String header =
        JDBCUtils.getCompliantIdentifier(pathTable(project, scenario, NodusC.SUFFIX_HEADER));
    String detail =
        JDBCUtils.getCompliantIdentifier(pathTable(project, scenario, NodusC.SUFFIX_DETAIL));
    String projection = projection(detail);
    String legacy = projection + pathJoin(header, detail) + " WHERE ";
    String sql = query.stripLeading();
    if (sql.regionMatches(true, 0, legacy, 0, legacy.length())
        && ResultQueries.hasRowwiseProjection(sql.substring(legacy.length()))) {
      return sql.substring(0, projection.length())
          + pathIndexColumn(detail)
          + sql.substring(projection.length());
    }
    return query;
  }

  static String field(String field) {
    return JDBCUtils.getQuotedCompliantIdentifier(field);
  }
}
