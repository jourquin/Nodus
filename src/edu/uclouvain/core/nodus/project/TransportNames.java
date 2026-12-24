/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

package edu.uclouvain.core.nodus.project;

import java.util.Objects;
import java.util.function.Function;

/** Reads optional transport labels from a project's properties. */
public final class TransportNames {
  private TransportNames() {}

  /**
   * Reads the name associated with a transport mode.
   *
   * @param property project property lookup
   * @param mode mode ID
   * @return configured name, or an empty string if none is configured
   */
  public static String modeName(Function<String, String> property, int mode) {
    return name(property, "mode." + mode);
  }

  /**
   * Reads the name associated with a means of transport within a mode.
   *
   * @param property project property lookup
   * @param mode mode ID
   * @param means means ID
   * @return configured name, or an empty string if none is configured
   */
  public static String meansName(Function<String, String> property, int mode, int means) {
    return name(property, "means." + mode + "," + means);
  }

  private static String name(Function<String, String> property, String key) {
    return Objects.toString(property.apply(key), "").strip();
  }
}
