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

package edu.uclouvain.core.nodus.database.gui;

import com.bbn.openmap.Environment;
import edu.uclouvain.core.nodus.database.JdbcPasswordStore;
import edu.uclouvain.core.nodus.database.ProjectJdbcPasswords;
import edu.uclouvain.core.nodus.database.ProjectJdbcPasswords.Entry;
import edu.uclouvain.core.nodus.database.ProjectJdbcPasswords.MigrationChoice;
import edu.uclouvain.core.nodus.database.ProjectJdbcPasswords.PromptReason;
import edu.uclouvain.core.nodus.database.ProjectJdbcPasswords.Warning;
import java.awt.Component;
import java.awt.GraphicsEnvironment;
import java.awt.SecondaryLoop;
import java.awt.Toolkit;
import java.io.IOException;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import javax.swing.JCheckBox;
import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;

/** Prompts for JDBC passwords and waits for system unlock requests without blocking the EDT. */
public class JdbcPasswordDialog implements ProjectJdbcPasswords.Dialogs {
  private final Component owner;
  private final String user;

  /**
   * Creates the prompts for a database connection.
   *
   * @param owner parent component for the dialogs, or null for an unowned dialog
   * @param user database account name to display, or an empty string to omit it
   */
  public JdbcPasswordDialog(Component owner, String user) {
    this.owner = owner;
    this.user = user;
  }

  @Override
  public Entry password(PromptReason reason) throws SQLException {
    String message = switch (reason) {
      case MISSING -> text("Enter", "Enter the database password.");
      case UNAVAILABLE -> text(
          "Enter_session",
          "The system credential store is unavailable. "
              + "Enter the database password for this session.");
      case REJECTED ->
          text("Rejected", "The database rejected the saved password. Enter it again.");
      case CONFLICTING -> text(
          "Conflicting",
          "The project contains conflicting database passwords. Enter the correct password.");
      case URL_PASSWORD_REJECTED -> text(
          "Url_password_rejected",
          "The database rejected the password in the JDBC URL. Enter the correct password.");
    };
    if (GraphicsEnvironment.isHeadless()) {
      throw new SQLException(message);
    }
    JPasswordField password = new JPasswordField(24);
    password.getAccessibleContext().setAccessibleName(title());
    JCheckBox remember = new JCheckBox(
        text("Remember", "Remember password in the system credential store"));
    remember.setVisible(reason != PromptReason.UNAVAILABLE && reason != PromptReason.CONFLICTING
        && reason != PromptReason.URL_PASSWORD_REJECTED);
    String account = user.isEmpty() ? "" : text("User", "Database user") + " " + user;
    Object[] fields = account.isEmpty() ? new Object[] {message, password, remember}
        : new Object[] {message, account, password, remember};
    try {
      if (JOptionPane.showConfirmDialog(owner, fields, title(), JOptionPane.OK_CANCEL_OPTION,
          JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
        return null;
      }
      char[] chars = password.getPassword();
      try {
        return new Entry(new String(chars), remember.isSelected());
      } finally {
        Arrays.fill(chars, '\0');
      }
    } finally {
      password.setText("");
    }
  }

  @Override
  public MigrationChoice migrate() {
    return chooseMigration(
        text("Migration_prompt", "This project stores its database password in the project file.\n"
            + "Move it to the system credential store for your user account?"),
        text("Keep", "Use existing password"));
  }

  @Override
  public MigrationChoice migrateUrlPassword() {
    return chooseMigration(
        text("Url_migration_prompt", "This project's JDBC URL contains a database password.\n"
            + "Move it to the system credential store for your user account?\n"
            + "Using it for this session leaves the password in the project file."),
        text("Use_for_session", "Use for this session"));
  }

  private MigrationChoice chooseMigration(String message, String keepOption) {
    if (GraphicsEnvironment.isHeadless()) {
      return MigrationChoice.KEEP;
    }
    Object[] options = {text("Migrate", "Migrate password"), keepOption,
      text("Cancel", "Cancel opening")};
    int choice = JOptionPane.showOptionDialog(owner, message,
        title(), JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE,
        null, options, options[1]);
    return switch (choice) {
      case 0 -> MigrationChoice.MIGRATE;
      case 1 -> MigrationChoice.KEEP;
      default -> MigrationChoice.CANCEL;
    };
  }

  @Override
  public boolean useUrlPasswordForSession() {
    String message = text("Url_store_failed",
        "Nodus could not save or verify the password in the system credential store.\n"
            + "The password is still in the project file.");
    if (GraphicsEnvironment.isHeadless()) {
      System.err.println(message);
      return false;
    }
    Object[] options = {text("Use_for_session", "Use for this session"),
      text("Cancel", "Cancel opening")};
    return JOptionPane.showOptionDialog(
        owner, message, title(), JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
        null, options, options[1]) == 0;
  }

  @Override
  public void warn(Warning warning) {
    String message = switch (warning) {
      case STORE_UNAVAILABLE -> text("Store_failed",
          "Nodus could not save the password in the system credential store.\n"
              + "This connection can continue for the current session.");
      case MIGRATION_INCOMPLETE -> text("Migration_failed",
          "Nodus saved the password securely but could not finish updating the project files.\n"
              + "This connection can continue for the current session.");
    };
    if (GraphicsEnvironment.isHeadless()) {
      System.err.println(message);
    } else {
      JOptionPane.showMessageDialog(owner, message, title(), JOptionPane.WARNING_MESSAGE);
    }
  }

  private static String title() {
    return text("Title", "Database password");
  }

  private static String text(String key, String fallback) {
    return Environment.getI18n().get(JdbcPasswordDialog.class, key, fallback);
  }

  /**
   * Creates a credential store accessor that keeps Swing responsive during native unlock prompts.
   *
   * @return the system credential store accessor
   */
  public static JdbcPasswordStore systemStore() {
    return new JdbcPasswordStore() {
      private final JdbcPasswordStore nativeStore = JdbcPasswordStore.system();

      @Override
      public String find(String key) throws IOException {
        return access(() -> nativeStore.find(key));
      }

      @Override
      public void save(String key, String password) throws IOException {
        access(() -> {
          nativeStore.save(key, password);
          return null;
        });
      }
    };
  }

  @FunctionalInterface
  private interface StoreAccess<T> {
    T run() throws IOException;
  }

  private static <T> T access(StoreAccess<T> operation) throws IOException {
    if (!SwingUtilities.isEventDispatchThread()) {
      return operation.run();
    }
    SecondaryLoop waiting = Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
    SwingWorker<T, Void> worker = new SwingWorker<>() {
      @Override
      protected T doInBackground() throws IOException {
        return operation.run();
      }

      @Override
      protected void done() {
        waiting.exit();
      }
    };
    worker.execute();
    waiting.enter();
    try {
      return worker.get();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("Waiting for the credential store was interrupted.");
    } catch (ExecutionException e) {
      if (e.getCause() instanceof IOException failure) {
        throw failure;
      }
      throw new IOException("The operating system credential store is unavailable.");
    }
  }
}
