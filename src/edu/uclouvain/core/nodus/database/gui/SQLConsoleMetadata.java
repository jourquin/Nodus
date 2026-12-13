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

package edu.uclouvain.core.nodus.database.gui;

import com.bbn.openmap.Environment;
import com.bbn.openmap.util.I18n;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.List;
import javax.swing.tree.DefaultMutableTreeNode;

/** Builds a detached database metadata tree without touching the visible Swing model. */
final class SQLConsoleMetadata {

  private static final I18n i18n = Environment.getI18n();

  private SQLConsoleMetadata() {}

  /** A base table and its exact namespace as reported by the JDBC driver. */
  static final class TableNode extends DefaultMutableTreeNode {
    private static final long serialVersionUID = 1L;
    /** Catalog containing the table, when reported by the driver. */
    final String catalog;
    /** Schema containing the table, when reported by the driver. */
    final String schema;

    TableNode(String name, String catalog, String schema) {
      super(name);
      this.catalog = catalog;
      this.schema = schema;
    }

    String name() {
      return (String) getUserObject();
    }

    String namespace() {
      return schema != null ? schema : catalog;
    }

    String qualifiedLabel() {
      String namespace = namespace();
      return namespace == null ? name() : namespace + "." + name();
    }
  }

  static DefaultMutableTreeNode build(Connection jdbcConnection, DatabaseMetaData metaData) {
    DefaultMutableTreeNode rebuiltRoot = new DefaultMutableTreeNode("");

    // Now rebuild the tree below its root
    try {
      // Start by naming the root node from its URL:
      rebuiltRoot.setUserObject(metaData.getURL());

      List<TableNode> tables = new ArrayList<>();
      try (ResultSet result = JDBCUtils.getTables()) {
        while (result.next()) {
          String name = result.getString("TABLE_NAME");
          if (name.indexOf('$') >= 0) {
            continue;
          }
          TableNode table =
              new TableNode(name, result.getString("TABLE_CAT"), result.getString("TABLE_SCHEM"));
          tables.add(table);
          rebuiltRoot.add(table);
          String remark = result.getString("REMARKS");
          if (remark != null && !remark.isBlank()) {
            makeDetachedNode(remark, table);
          }
        }
      }

      for (TableNode tableNode : tables) {
        String name = tableNode.name();
        try (ResultSet col = JDBCUtils.getExistingColumns(jdbcConnection, name)) {
          while (col.next()) {
            String c = col.getString(4);
            DefaultMutableTreeNode columnNode = makeDetachedNode(c, tableNode);
            String type = col.getString(6);

            makeDetachedNode(
                MessageFormat.format(i18n.get(SQLConsole.class, "Type", "Type: {0}"), type),
                columnNode);

            boolean nullable = col.getInt(11) != DatabaseMetaData.columnNoNulls;

            makeDetachedNode(
                MessageFormat.format(
                    i18n.get(SQLConsole.class, "Nullable", "Nullable: {0}"), nullable),
                columnNode);
          }
        }

        DefaultMutableTreeNode indexesNode =
            makeDetachedNode(i18n.get(SQLConsole.class, "Indices", "Indices"), tableNode);

        // The tree shows index definitions. Exact cardinality and page counts can scan large
        // indexes and are unused here.
        try (ResultSet ind =
            metaData.getIndexInfo(tableNode.catalog, tableNode.schema, name, false, true)) {
          String oldiname = null;
          DefaultMutableTreeNode indexNode = null;

          while (ind.next()) {
            boolean nonunique = ind.getBoolean(4);
            String iname = ind.getString(6);

            if (oldiname == null || !oldiname.equals(iname)) {
              indexNode = makeDetachedNode(iname, indexesNode);
              makeDetachedNode(
                  MessageFormat.format(
                      i18n.get(SQLConsole.class, "Unique", "Unique: {0}"), !nonunique),
                  indexNode);
              oldiname = iname;
            }

            makeDetachedNode(ind.getString(9), indexNode);
          }
        } catch (SQLException se) {
          indexesNode.removeAllChildren();
          addMetadataError(indexesNode, se);
        }
      }

      DefaultMutableTreeNode propertiesNode =
          makeDetachedNode(i18n.get(SQLConsole.class, "Properties", "Properties"), rebuiltRoot);

      makeDetachedNode(
          MessageFormat.format(
              i18n.get(SQLConsole.class, "User", "User: {0}"), metaData.getUserName()),
          propertiesNode);
      makeDetachedNode(
          MessageFormat.format(
              i18n.get(SQLConsole.class, "ReadOnly", "ReadOnly: {0}"), jdbcConnection.isReadOnly()),
          propertiesNode);
      makeDetachedNode(
          MessageFormat.format(
              i18n.get(SQLConsole.class, "AutoCommit", "AutoCommit: {0}"),
              jdbcConnection.getAutoCommit()),
          propertiesNode);
      makeDetachedNode(
          MessageFormat.format(
              i18n.get(SQLConsole.class, "Driver", "Driver: {0}"), metaData.getDriverName()),
          propertiesNode);
      makeDetachedNode(
          MessageFormat.format(
              i18n.get(SQLConsole.class, "Product", "Product: {0}"),
              metaData.getDatabaseProductName()),
          propertiesNode);
      makeDetachedNode(
          MessageFormat.format(
              i18n.get(SQLConsole.class, "Version", "Version: {0}"),
              metaData.getDatabaseProductVersion()),
          propertiesNode);
    } catch (SQLException se) {
      addMetadataError(rebuiltRoot, se);
    }

    return rebuiltRoot;
  }

  /** Shows a JDBC metadata failure next to the part of the tree that could not be loaded. */
  private static void addMetadataError(DefaultMutableTreeNode parent, SQLException error) {
    DefaultMutableTreeNode errorNode =
        makeDetachedNode(
            i18n.get(SQLConsole.class, "Error_getting_metadata", "Error getting metadata") + ":",
            parent);
    makeDetachedNode(error.getMessage(), errorNode);
    makeDetachedNode(error.getSQLState(), errorNode);
  }

  /** Builds a detached tree node hierarchy that can safely be prepared off the EDT. */
  private static DefaultMutableTreeNode makeDetachedNode(
      Object userObject, DefaultMutableTreeNode parent) {
    DefaultMutableTreeNode node = new DefaultMutableTreeNode(userObject);

    if (parent != null) {
      parent.add(node);
    }

    return node;
  }
}
