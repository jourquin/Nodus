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
 * SQL syntax highlighting for the Nodus database console.
 *
 * <p>{@link edu.uclouvain.core.nodus.database.sql.NodusSQLTokenMaker} produces RSyntaxTextArea
 * tokens for SQL and Nodus-specific console commands. It is derived from a JFlex scanner and
 * adapted to process editor line buffers.
 *
 * <p>This is a display lexer, not the SQL execution engine. Consult the token maker class
 * documentation before regenerating it, because the generated scanner requires local adaptations.
 */
package edu.uclouvain.core.nodus.database.sql;
