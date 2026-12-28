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

package edu.uclouvain.core.nodus.utils;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.utils.NodusPreferences.MapServerApproval;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Checks preference migration and version isolation using a temporary home directory. */
class NodusPreferencesTest {
  @TempDir Path home;

  @Test
  void revokesOnlyTheSelectedMapServerAndKeepsLaterApprovalsAcrossAStaleSave() throws Exception {
    Path project = home.resolve("A project.nodus");
    Path other = home.resolve("B project.nodus");
    String server = "http://localhost:8080";
    String extra = "https://maps.example.test:443";
    NodusPreferences.approveMapServer(home, other, server);
    NodusPreferences.approveMapServer(home, project, server);
    final Properties stale = NodusPreferences.load(home);
    NodusPreferences.approveMapServer(home, project, extra);
    MapServerApproval approval = new MapServerApproval(project.toString(), server);
    MapServerApproval recent = new MapServerApproval(project.toString(), extra);
    MapServerApproval unrelated = new MapServerApproval(other.toString(), server);
    assertEquals(
        List.of(approval, recent, unrelated), NodusPreferences.getMapServerApprovals(home));

    NodusPreferences.revokeMapServer(home, approval);
    NodusPreferences.revokeMapServer(home, approval);
    NodusPreferences.save(home, stale);
    assertEquals(List.of(recent, unrelated), NodusPreferences.getMapServerApprovals(home));
    assertFalse(NodusPreferences.isMapServerApproved(home, project, server));
    assertTrue(NodusPreferences.isMapServerApproved(home, other, server));

    NodusPreferences.revokeMapServer(home, recent);
    assertEquals(List.of(unrelated), NodusPreferences.getMapServerApprovals(home));
    assertFalse(NodusPreferences.load(home).containsKey("mapServers." + project));
  }

  @Test
  void legacyPreferencesAreCopiedExactlyAndFutureSavesLeaveTheOriginalIntact() throws Exception {
    Path legacy = home.resolve(".nodus8.properties");
    byte[] original =
        "# Saved settings\r\nlocale=fr_FR\r\ncustom.value=café\r\n"
            .getBytes(StandardCharsets.ISO_8859_1);
    Files.write(legacy, original);

    Properties preferences = NodusPreferences.load(home);
    assertEquals("fr_FR", preferences.getProperty("locale"));
    assertEquals("café", preferences.getProperty("custom.value"));
    assertArrayEquals(original, Files.readAllBytes(home.resolve(".nodus9.properties")));
    assertArrayEquals(original, Files.readAllBytes(legacy));

    preferences.setProperty("locale", "en");
    NodusPreferences.save(home, preferences);
    assertEquals("en", NodusPreferences.load(home).getProperty("locale"));
    assertArrayEquals(original, Files.readAllBytes(legacy));
  }

  @Test
  void existingNodus9PreferencesTakePrecedenceWithoutImportingLegacyKeys() throws Exception {
    Files.writeString(home.resolve(".nodus8.properties"), "locale=fr_FR\nlegacy.only=true\n");
    Path current = home.resolve(".nodus9.properties");
    String saved = "# Current settings\nlocale=en\n";
    Files.writeString(current, saved);

    Properties preferences = NodusPreferences.load(home);
    assertEquals("en", preferences.getProperty("locale"));
    assertFalse(preferences.containsKey("legacy.only"));
    assertEquals(saved, Files.readString(current));
  }

  @Test
  void emptyNodus9FileIsNotReplacedByLegacyPreferences() throws Exception {
    Files.writeString(home.resolve(".nodus8.properties"), "locale=fr_FR\n");
    Path current = Files.createFile(home.resolve(".nodus9.properties"));

    assertTrue(NodusPreferences.load(home).isEmpty());
    assertEquals(0, Files.size(current));
  }

  @Test
  void freshInstallationStartsWithDefaultsAndSavesOnlyNodus9Preferences() throws Exception {
    Properties preferences = NodusPreferences.load(home);
    assertTrue(preferences.isEmpty());
    preferences.setProperty("locale", "en");
    NodusPreferences.save(home, preferences);

    assertEquals(preferences, NodusPreferences.load(home));
    assertTrue(Files.isRegularFile(home.resolve(".nodus9.properties")));
    assertFalse(Files.exists(home.resolve(".nodus8.properties")));
  }

  @Test
  void staleApplicationSavePreservesCurrentProjectRegistrations() throws Exception {
    Path project = home.resolve("Local project.nodus");
    Path other = home.resolve("Other project.nodus");
    NodusPreferences.registerProjectCode(home, project, "initial");
    Properties stale = NodusPreferences.load(home);
    NodusPreferences.registerProjectCode(home, project, "updated");
    NodusPreferences.registerProjectCode(home, other, "other");

    stale.setProperty("locale", "fr_FR");
    NodusPreferences.save(home, stale);
    assertEquals("updated", NodusPreferences.registeredProjectCode(home, project));
    assertEquals("other", NodusPreferences.registeredProjectCode(home, other));
    assertEquals("fr_FR", NodusPreferences.load(home).getProperty("locale"));
  }

  @Test
  void staleApplicationSavePreservesEditsToProjectDeveloperHooks() throws Exception {
    Path file = home.resolve(".nodus9.properties");
    Path project = home.resolve("Local project.nodus");
    final Path other = home.resolve("Other project.nodus");
    Properties original = new Properties();
    original.setProperty("F9." + project, "example.OldHook");
    try (var output = Files.newOutputStream(file)) {
      original.store(output, null);
    }
    final Properties stale = NodusPreferences.load(home);
    original.remove("F9." + project);
    original.setProperty("F9." + other, "example.NewHook");
    try (var output = Files.newOutputStream(file)) {
      original.store(output, null);
    }

    stale.setProperty("locale", "fr_FR");
    NodusPreferences.save(home, stale);
    assertNull(NodusPreferences.projectDeveloperHook(home, project));
    assertEquals("example.NewHook", NodusPreferences.projectDeveloperHook(home, other));
    assertEquals("fr_FR", NodusPreferences.load(home).getProperty("locale"));
  }

  @Test
  void unregisteringAMissingProjectSurvivesAStalePreferencesSave() throws Exception {
    Path moved = Files.createFile(home.resolve("Ancien projet É.nodus")).toRealPath();
    final Path other = moved.resolveSibling("Other project.nodus");
    Properties settings = new Properties();
    settings.setProperty("locale", "fr_FR");
    NodusPreferences.rememberRecentProject(settings, moved.toString());
    NodusPreferences.save(home, settings);
    NodusPreferences.registerProjectCode(home, other, "other");
    NodusPreferences.registerProjectCode(home, moved, "moved");
    final Properties stale = NodusPreferences.load(home);
    Files.delete(moved);

    assertEquals(List.of(moved.toString(), other.toString()),
        NodusPreferences.getRegisteredProjects(home));
    NodusPreferences.unregisterProject(home, moved.toString());
    NodusPreferences.unregisterProject(home, moved.toString());
    assertEquals("fr_FR", NodusPreferences.load(home).getProperty("locale"));
    assertTrue(NodusPreferences.getRecentProjects(NodusPreferences.load(home)).isEmpty());

    NodusPreferences.save(home, stale);
    assertNull(NodusPreferences.registeredProjectCode(home, moved));
    assertEquals("other", NodusPreferences.registeredProjectCode(home, other));
    assertEquals(List.of(other.toString()), NodusPreferences.getRegisteredProjects(home));
  }

  @Test
  void recentProjectsSeedFromTheLastProjectAndPersistWithMostRecentFirst() throws Exception {
    Path directory = Files.createDirectory(home.resolve("Projects")).toRealPath();
    Path lastProject = Files.createFile(directory.resolve("Existing project.nodus"));
    Properties preferences = new Properties();
    preferences.setProperty(NodusC.PROP_LAST_PATH, directory.toString());
    preferences.setProperty(NodusC.PROP_LAST_PROJECT, lastProject.getFileName().toString());
    NodusPreferences.save(home, preferences);

    preferences = NodusPreferences.load(home);
    assertEquals(List.of(lastProject.toString()), NodusPreferences.getRecentProjects(preferences));

    for (String name : List.of("A", "B", "C", "D", "É")) {
      Path project = Files.createFile(directory.resolve(name + ".nodus"));
      NodusPreferences.rememberRecentProject(preferences, project.toString());
    }
    NodusPreferences.rememberRecentProject(preferences, directory.resolve("./B.nodus").toString());
    preferences.remove(NodusC.PROP_LAST_PROJECT);
    NodusPreferences.save(home, preferences);

    assertEquals(
        List.of("B", "É", "D", "C", "A").stream()
            .map(name -> directory.resolve(name + ".nodus").toString())
            .collect(java.util.stream.Collectors.toList()),
        NodusPreferences.getRecentProjects(NodusPreferences.load(home)));
  }

  @Test
  void recentProjectsCollapseEquivalentPathsAndKeepSeparateProjectsWithTheSameName()
      throws IOException {
    Path projects = Files.createDirectory(home.resolve("Projects")).toRealPath();
    Path other = Files.createDirectory(projects.resolve("Archive"));
    Path project = Files.createFile(projects.resolve("demo.nodus"));
    Path otherProject = Files.createFile(other.resolve("demo.nodus"));
    Properties settings = new Properties();
    settings.setProperty("recentProject.0", other.resolve("../demo.nodus").toString());
    settings.setProperty("recentProject.1", otherProject.toString());
    settings.setProperty("recentProject.2", project.toString());
    settings.setProperty("recentProject.3", projects.resolve("Missing.nodus").toString());

    assertEquals(List.of(project.toString(), otherProject.toString()),
        NodusPreferences.getRecentProjects(settings));
    NodusPreferences.rememberRecentProject(settings, otherProject.toString());
    assertEquals(otherProject.toString(), settings.getProperty("recentProject.0"));
    assertEquals(project.toString(), settings.getProperty("recentProject.1"));
    assertNull(settings.getProperty("recentProject.2"));
    assertNull(settings.getProperty("recentProject.3"));
  }

  @Test
  void cleanupPrunesMissingEntriesAndPreservesCurrentDiskSettings() throws IOException {
    Path removed = Files.createFile(home.resolve("Removed.nodus")).toRealPath();
    Path existing = Files.createFile(home.resolve("Existing.nodus")).toRealPath();
    Properties settings = new Properties();
    settings.setProperty("locale", "en");
    NodusPreferences.rememberRecentProject(settings, existing.toString());
    NodusPreferences.rememberRecentProject(settings, removed.toString());
    NodusPreferences.save(home, settings);
    NodusPreferences.registerProjectCode(home, removed, "old fingerprint");
    NodusPreferences.registerProjectCode(
        home, home.resolve("Not recent.nodus"), "old fingerprint");
    final Properties stale = NodusPreferences.load(home);

    Properties current = NodusPreferences.load(home);
    current.setProperty("locale", "fr_FR");
    NodusPreferences.save(home, current);
    NodusPreferences.registerProjectCode(home, existing, "current fingerprint");
    Files.delete(removed);

    NodusPreferences.pruneMissingProjects(home, stale);
    Properties saved = NodusPreferences.load(home);
    assertEquals("fr_FR", saved.getProperty("locale"));
    assertEquals(existing.toString(), saved.getProperty("recentProject.0"));
    assertNull(saved.getProperty("recentProject.1"));
    assertEquals(List.of(existing.toString()), NodusPreferences.getRecentProjects(stale));
    assertEquals(List.of(existing.toString()), NodusPreferences.getRegisteredProjects(home));
    assertEquals("current fingerprint", NodusPreferences.registeredProjectCode(home, existing));

    NodusPreferences.save(home, stale);
    assertEquals(List.of(existing.toString()), NodusPreferences.getRegisteredProjects(home));
  }
}
