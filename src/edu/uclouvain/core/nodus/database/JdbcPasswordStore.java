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

package edu.uclouvain.core.nodus.database;

import java.io.IOException;

/** The current user's system credential store for passwords used by JDBC. */
public interface JdbcPasswordStore {
  /**
   * Reads a credential without treating an unavailable store as a missing item.
   *
   * @param key opaque credential identifier
   * @return the password, or null if there is no entry
   * @throws IOException if the operating system cannot read the store
   */
  String find(String key) throws IOException;

  /**
   * Saves or updates a local credential.
   *
   * @param key opaque credential identifier
   * @param password JDBC password
   * @throws IOException if the operating system cannot save the credential
   */
  void save(String key, String password) throws IOException;

  /**
   * Creates a system credential store accessor.
   *
   * @return an accessor that loads the platform-specific store only when needed
   */
  static JdbcPasswordStore system() {
    return new SystemJdbcPasswordStore();
  }
}
