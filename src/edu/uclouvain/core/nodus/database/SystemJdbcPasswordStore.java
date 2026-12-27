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

import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.NativeLong;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Calls the system stores directly so passwords never appear in command arguments. */
final class SystemJdbcPasswordStore implements JdbcPasswordStore {
  private static final String SERVICE = "Nodus JDBC";
  private JdbcPasswordStore backend;

  @Override
  public String find(String key) throws IOException {
    try {
      return backend().find(key);
    } catch (LinkageError | SecurityException e) {
      throw unavailable();
    }
  }

  @Override
  public void save(String key, String password) throws IOException {
    try {
      backend().save(key, password);
    } catch (LinkageError | SecurityException e) {
      throw unavailable();
    }
  }

  private synchronized JdbcPasswordStore backend() throws IOException {
    if (backend == null) {
      if (Platform.isMac()) {
        backend = new MacKeychain();
      } else if (Platform.isWindows()) {
        backend = new WindowsCredentials();
      } else if (Platform.isLinux()) {
        backend = LinuxSecretService.getInstance();
      } else {
        throw unavailable();
      }
    }
    return backend;
  }

  private static IOException unavailable() {
    return new IOException("The operating system credential store is unavailable.");
  }

  private static String decode(byte[] data) {
    try {
      return new String(data, StandardCharsets.UTF_8);
    } finally {
      Arrays.fill(data, (byte) 0);
    }
  }

  interface SecurityFramework extends Library {
    int SecItemCopyMatching(Pointer query, PointerByReference result);

    int SecItemAdd(Pointer attributes, PointerByReference result);

    int SecItemUpdate(Pointer query, Pointer attributes);
  }

  interface CoreFoundation extends Library {
    Pointer CFDictionaryCreateMutable(Pointer allocator, NativeLong capacity,
        Pointer keyCallbacks, Pointer valueCallbacks);

    void CFDictionarySetValue(Pointer dictionary, Pointer key, Pointer value);

    Pointer CFStringCreateWithCString(Pointer allocator, String string, int encoding);

    Pointer CFDataCreate(Pointer allocator, byte[] bytes, NativeLong length);

    NativeLong CFDataGetLength(Pointer data);

    Pointer CFDataGetBytePtr(Pointer data);

    void CFRelease(Pointer object);
  }

  private static final class MacKeychain implements JdbcPasswordStore {
    private static final int ITEM_NOT_FOUND = -25300;
    private static final int DUPLICATE_ITEM = -25299;
    private static final int UTF8 = 0x08000100;
    private static final String FRAMEWORKS = "/System/Library/Frameworks/";
    private static final String SECURITY = FRAMEWORKS + "Security.framework/Security";
    private static final String FOUNDATION = FRAMEWORKS + "CoreFoundation.framework/CoreFoundation";
    private final SecurityFramework security = Native.load(SECURITY, SecurityFramework.class);
    private final CoreFoundation cf = Native.load(FOUNDATION, CoreFoundation.class);
    private final NativeLibrary constants = NativeLibrary.getInstance(SECURITY);
    private final NativeLibrary foundationConstants = NativeLibrary.getInstance(FOUNDATION);

    @Override
    public String find(String key) throws IOException {
      Pointer query = query(key);
      try {
        cf.CFDictionarySetValue(query, constant("kSecReturnData"),
            value(foundationConstants, "kCFBooleanTrue"));
        PointerByReference result = new PointerByReference();
        int status = security.SecItemCopyMatching(query, result);
        if (status == ITEM_NOT_FOUND) {
          return null;
        }
        check(status);
        Pointer data = result.getValue();
        try {
          int size = cf.CFDataGetLength(data).intValue();
          return size == 0 ? "" : decode(cf.CFDataGetBytePtr(data).getByteArray(0, size));
        } finally {
          cf.CFRelease(data);
        }
      } finally {
        cf.CFRelease(query);
      }
    }

    @Override
    public void save(String key, String password) throws IOException {
      Pointer query = query(key);
      Pointer attributes = dictionary();
      byte[] bytes = password.getBytes(StandardCharsets.UTF_8);
      try {
        Pointer data = cf.CFDataCreate(null, bytes, new NativeLong(bytes.length));
        try {
          Pointer valueData = constant("kSecValueData");
          cf.CFDictionarySetValue(query, valueData, data);
          int status = security.SecItemAdd(query, null);
          if (status == DUPLICATE_ITEM) {
            Pointer match = query(key);
            try {
              cf.CFDictionarySetValue(attributes, valueData, data);
              status = security.SecItemUpdate(match, attributes);
            } finally {
              cf.CFRelease(match);
            }
          }
          check(status);
        } finally {
          cf.CFRelease(data);
        }
      } finally {
        Arrays.fill(bytes, (byte) 0);
        cf.CFRelease(attributes);
        cf.CFRelease(query);
      }
    }

    private Pointer query(String key) {
      Pointer query = dictionary();
      cf.CFDictionarySetValue(query, constant("kSecClass"), constant("kSecClassGenericPassword"));
      putString(query, "kSecAttrService", SERVICE);
      putString(query, "kSecAttrAccount", key);
      return query;
    }

    private void putString(Pointer dictionary, String name, String string) {
      Pointer text = cf.CFStringCreateWithCString(null, string, UTF8);
      try {
        cf.CFDictionarySetValue(dictionary, constant(name), text);
      } finally {
        cf.CFRelease(text);
      }
    }

    private Pointer dictionary() {
      return cf.CFDictionaryCreateMutable(null, new NativeLong(0),
          foundationConstants.getGlobalVariableAddress("kCFTypeDictionaryKeyCallBacks"),
          foundationConstants.getGlobalVariableAddress("kCFTypeDictionaryValueCallBacks"));
    }

    private Pointer constant(String name) {
      return value(constants, name);
    }

    private static Pointer value(NativeLibrary library, String name) {
      return library.getGlobalVariableAddress(name).getPointer(0);
    }

    private static void check(int status) throws IOException {
      if (status != 0) {
        throw new IOException("Could not access macOS Keychain (status " + status + ").");
      }
    }
  }

  interface Advapi32 extends StdCallLibrary {
    boolean CredReadW(WString target, int type, int flags, PointerByReference credential);

    boolean CredWriteW(WindowsCredential credential, int flags);

    void CredFree(Pointer buffer);
  }

  @Structure.FieldOrder({"flags", "type", "target", "comment", "lastWrittenLow", "lastWrittenHigh",
    "size", "blob", "persist", "attributeCount", "attributes", "alias", "user"})
  public static final class WindowsCredential extends Structure {
    public int flags;
    public int type;
    public WString target;
    public WString comment;
    public int lastWrittenLow;
    public int lastWrittenHigh;
    public int size;
    public Pointer blob;
    public int persist;
    public int attributeCount;
    public Pointer attributes;
    public WString alias;
    public WString user;

    public WindowsCredential() {}

    WindowsCredential(Pointer pointer) {
      super(pointer);
      read();
    }
  }

  private static final class WindowsCredentials implements JdbcPasswordStore {
    private static final int GENERIC = 1;
    private static final int PERSIST_LOCAL_MACHINE = 2;
    private static final int NOT_FOUND = 1168;
    private final Advapi32 api = Native.load("Advapi32", Advapi32.class);

    @Override
    public String find(String key) throws IOException {
      PointerByReference result = new PointerByReference();
      if (!api.CredReadW(target(key), GENERIC, 0, result)) {
        if (Native.getLastError() == NOT_FOUND) {
          return null;
        }
        throw unavailable();
      }
      Pointer pointer = result.getValue();
      try {
        WindowsCredential item = new WindowsCredential(pointer);
        return item.size == 0 ? "" : decode(item.blob.getByteArray(0, item.size));
      } finally {
        api.CredFree(pointer);
      }
    }

    @Override
    public void save(String key, String password) throws IOException {
      byte[] bytes = password.getBytes(StandardCharsets.UTF_8);
      try (Memory blob = new Memory(Math.max(1, bytes.length))) {
        try {
          blob.write(0, bytes, 0, bytes.length);
          WindowsCredential item = new WindowsCredential();
          item.type = GENERIC;
          item.target = target(key);
          item.user = new WString(SERVICE);
          item.persist = PERSIST_LOCAL_MACHINE;
          item.blob = blob;
          item.size = bytes.length;
          if (!api.CredWriteW(item, 0)) {
            throw unavailable();
          }
        } finally {
          blob.clear();
        }
      } finally {
        Arrays.fill(bytes, (byte) 0);
      }
    }

    private static WString target(String key) {
      return new WString(SERVICE + "/" + key);
    }
  }

  interface LibSecret extends Library {
    Pointer secret_schema_new(String name, int flags, Object... attributes);

    void secret_schema_unref(Pointer schema);

    Pointer secret_attributes_build(Pointer schema, Object... attributes);

    Pointer secret_password_lookupv_sync(Pointer schema, Pointer attributes, Pointer cancellable,
        PointerByReference error);

    boolean secret_password_storev_sync(Pointer schema, Pointer attributes, String collection,
        String label, String password, Pointer cancellable, PointerByReference error);

    void secret_password_free(Pointer password);
  }

  interface GLib extends Library {
    void g_hash_table_unref(Pointer table);

    void g_error_free(Pointer error);
  }

  interface Gio extends Library {
    Pointer g_cancellable_new();

    void g_cancellable_cancel(Pointer cancellable);
  }

  interface GObject extends Library {
    void g_object_unref(Pointer object);
  }

  private static final class LinuxSecretService implements JdbcPasswordStore {
    private static final String ATTRIBUTE = "connection";
    private static final ScheduledExecutorService TIMEOUTS =
        Executors.newSingleThreadScheduledExecutor(task -> {
          Thread thread = new Thread(task, "Nodus-Secret-Service-timeout");
          thread.setDaemon(true);
          return thread;
        });
    // Keep libsecret loaded for as long as GLib can use the types it registers.
    private static LinuxSecretService instance;
    private final LibSecret api = Native.load("libsecret-1.so.0", LibSecret.class);
    private final GLib glib = Native.load("libglib-2.0.so.0", GLib.class);
    private final Gio gio = Native.load("libgio-2.0.so.0", Gio.class);
    private final GObject gobject = Native.load("libgobject-2.0.so.0", GObject.class);

    private static synchronized LinuxSecretService getInstance() {
      if (instance == null) {
        instance = new LinuxSecretService();
      }
      return instance;
    }

    @Override
    public String find(String key) throws IOException {
      try (Query query = new Query(key)) {
        Pointer password = api.secret_password_lookupv_sync(
            query.schema, query.attributes, query.cancellable, query.error);
        try {
          query.checkError();
          return password == null
              ? null
              : decode(Base64.getDecoder().decode(password.getString(0)));
        } catch (IllegalArgumentException e) {
          throw unavailable();
        } finally {
          if (password != null) {
            api.secret_password_free(password);
          }
        }
      }
    }

    @Override
    public void save(String key, String password) throws IOException {
      byte[] bytes = password.getBytes(StandardCharsets.UTF_8);
      try (Query query = new Query(key)) {
        // The text API takes NUL-terminated strings. Encode the entire JDBC password losslessly.
        boolean saved = api.secret_password_storev_sync(query.schema, query.attributes, "default",
            SERVICE, Base64.getEncoder().encodeToString(bytes), query.cancellable, query.error);
        query.checkError();
        if (!saved) {
          throw unavailable();
        }
      } finally {
        Arrays.fill(bytes, (byte) 0);
      }
    }

    private final class Query implements AutoCloseable {
      // Zero selects SECRET_SCHEMA_NONE and SECRET_SCHEMA_ATTRIBUTE_STRING respectively.
      private final Pointer schema = api.secret_schema_new(
          "edu.uclouvain.nodus.jdbc", 0, ATTRIBUTE, 0, null);
      private final Pointer attributes;
      private final PointerByReference error = new PointerByReference();
      private final Pointer cancellable = gio.g_cancellable_new();
      private final ScheduledFuture<?> timeout;
      private boolean closed;

      Query(String key) {
        attributes = api.secret_attributes_build(schema, ATTRIBUTE, key, null);
        timeout = TIMEOUTS.schedule(this::cancel, 45, TimeUnit.SECONDS);
      }

      void checkError() throws IOException {
        if (error.getValue() != null) {
          throw unavailable();
        }
      }

      private synchronized void cancel() {
        if (!closed) {
          gio.g_cancellable_cancel(cancellable);
        }
      }

      @Override
      public synchronized void close() {
        closed = true;
        timeout.cancel(false);
        gobject.g_object_unref(cancellable);
        if (error.getValue() != null) {
          glib.g_error_free(error.getValue());
        }
        glib.g_hash_table_unref(attributes);
        api.secret_schema_unref(schema);
      }
    }
  }
}
