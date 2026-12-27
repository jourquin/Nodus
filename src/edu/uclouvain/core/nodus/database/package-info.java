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

/**
 * Database connections, schema operations and table interchange.
 *
 * <p>{@link edu.uclouvain.core.nodus.database.JDBCUtils} provides table, field and index
 * operations, database metadata and value conversions. {@link
 * edu.uclouvain.core.nodus.database.JDBCField} and {@link
 * edu.uclouvain.core.nodus.database.JDBCIndex} describe schema elements used by those operations.
 *
 * <p>{@link edu.uclouvain.core.nodus.database.ProjectJdbcConnection} prepares JDBC connections.
 * {@link edu.uclouvain.core.nodus.database.ProjectJdbcPasswords} resolves JDBC passwords during
 * project opening and can migrate legacy passwords to the current user's system credential store
 * through {@link edu.uclouvain.core.nodus.database.JdbcPasswordStore}.
 *
 * <p>Format-specific table interchange and SQL/statistics dialogs live in the subpackages.
 */
package edu.uclouvain.core.nodus.database;
