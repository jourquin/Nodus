/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * Center for Operations Research and Econometrics (CORE)
 *
 * This file is part of Nodus and is distributed under the GNU General Public License,
 * version 3 or (at your option) any later version. See <https://www.gnu.org/licenses/>.
 */

package edu.uclouvain.core.nodus.compute.modalsplit;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;

/** Output selected before estimation so the same cost file can be checked again at save time. */
public final class ModalEstimationOutput {
  final LogitCostFile.Target target;
  private final String parameterTable;
  private final String mergedTable;

  private ModalEstimationOutput(LogitCostFile.Target target, String parameterTable,
      String mergedTable) {
    this.target = target;
    this.parameterTable = parameterTable;
    this.mergedTable = mergedTable;
  }

  /**
   * Validates requested table names and snapshots the cost files before confirmation.
   *
   * @param source source cost functions file
   * @param destination output cost functions file, possibly the source itself
   * @param mergedTable requested merged OD table, or an empty string
   * @param settings observed modal matrices used by the estimation
   * @return the output selection used for confirmation and saving
   * @throws IOException if the cost files cannot be read or the destination cannot be written
   */
  public static ModalEstimationOutput prepare(Path source, Path destination, String mergedTable,
      LogitCalibrationSettings settings) throws IOException {
    LogitCostFile.Target target = LogitCostFile.target(source, destination);
    String parameterTable =
        ModalParameterTable.nameForCostFile(target.file.getFileName().toString());
    String merged = ModalMatrixMerge.validateName(
        mergedTable, settings.getTables().values(), parameterTable);
    return new ModalEstimationOutput(target, parameterTable, merged);
  }

  /**
   * Identifies the cost functions file to update.
   *
   * @return the file that will receive the parameter table link
   */
  public Path costFile() {
    return target.file;
  }

  /**
   * Locates the HTML report alongside the cost functions file.
   *
   * @return the estimation report path for this output
   */
  public Path reportFile() {
    return LogitCalibration.reportPath(target.file);
  }

  /**
   * Identifies where the estimated parameters will be saved.
   *
   * @return the name of the parameter table
   */
  public String parameterTable() {
    return parameterTable;
  }

  /**
   * Identifies the optional merged matrix.
   *
   * @return the requested merged OD table name, or an empty string
   */
  public String mergedTable() {
    return mergedTable;
  }

  /**
   * Indicates whether saving writes to a separate cost file.
   *
   * @return whether the destination differs from the source
   */
  public boolean isCopy() {
    return target.isCopy();
  }

  /**
   * Indicates whether the user needs to confirm replacing a cost file.
   *
   * @return whether a separate destination already exists
   */
  public boolean requiresConfirmation() {
    return target.requiresConfirmation();
  }

  /**
   * Retains the destination's cost definitions when updating its parameter table link.
   *
   * @return the revised selection
   */
  public ModalEstimationOutput keepingDestination() {
    return new ModalEstimationOutput(target.keepingDestination(), parameterTable, mergedTable);
  }

  /**
   * Checks whether the parameter table exists and validates its schema if it does.
   *
   * @param connection the project's database connection
   * @return whether the table already exists
   * @throws Exception if the table cannot be inspected or its schema is incompatible
   */
  public boolean parameterTableExists(Connection connection) throws Exception {
    if (!ModalParameterTable.exists(connection, parameterTable)) {
      return false;
    }
    ModalParameterTable.checkSchema(connection, parameterTable);
    return true;
  }

  /**
   * Checks whether the requested merged matrix already exists.
   *
   * @param connection the project's database connection
   * @return whether an existing merged matrix needs overwrite confirmation
   * @throws SQLException if the table cannot be inspected
   */
  public boolean mergedTableExists(Connection connection) throws SQLException {
    return !mergedTable.isEmpty() && ModalMatrixMerge.exists(connection, mergedTable);
  }
}
