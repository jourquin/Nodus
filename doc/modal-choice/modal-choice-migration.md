# Modal-choice plugin migration in Nodus {#modal-choice-plugins-in-nodus-9.0}

Modal-choice implementations and estimators live in
`edu.uclouvain.core.nodus.compute.modalsplit`, alongside `compute.assign`. The estimation
dialog and its formula preview live in `edu.uclouvain.core.nodus.compute.modalsplit.gui`.
The previous `compute.assign.modalsplit` package was removed in Nodus 9.0.

## Upgrade an existing plugin JAR

When a project contains a plugin using the old `ModalSplitMethod`, `Path` or
`PathsForMode` classes, Nodus offers **Upgrade** or **Skip plugin**. Accepting the
upgrade rewrites the compiled references to these unchanged API classes, checks
that the converted classes can load, then installs the converted JAR under its
original name. No Java compiler or plugin source is required.

The original archive is preserved byte for byte beside it as `pluginName.jar.nodus8`.
Nodus does not load this backup and never overwrites an existing backup. The converted
plugin loads immediately, and Nodus no longer offers to upgrade that JAR. At the next
opening, Nodus asks you to review project trust because the JAR fingerprint changed.
Choose **Trust and register** to approve the converted JAR. **Skip plugin** leaves the
original JAR unchanged and continues loading the project without that modal method.

The converter updates class references, descriptors, generic signatures and literal
reflection names stored in Java's [class-file constant pool](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-4.html#jvms-4.4).
It preserves other JAR resources and uses an atomic file replacement after validation
and backup. Conversion failures leave the original JAR in place.

This is a migration of the three shared API types, not a repair tool for arbitrary
binary incompatibilities.

## Update source code or rebuild manually

1. Replace `edu.uclouvain.core.nodus.compute.assign.modalsplit` with
   `edu.uclouvain.core.nodus.compute.modalsplit` in Java and Groovy imports and any
   fully qualified class names. Update reflection strings and external configuration
   that explicitly names those classes as well.
2. Recompile Java plugins against `nodus9.jar` and the supplied libraries. The
   `ModalSplitMethod` lifecycle and `split(ODCell, List<PathsForMode>)` signature
   are unchanged apart from the package names of their types. Update imports for
   `ModalSplitMethod`, `PathsForMode` and `Path` together.
3. Replace the old plugin JAR in the project directory with the recompiled JAR.
   Remove duplicate old copies, then reopen the project. Groovy source scripts
   need updated imports. The automatic JAR converter does not edit source scripts.

The updated [MLogit example](https://github.com/jourquin/Nodus/blob/master/demo/MLogit/MLogit.java) and its compilation scripts
show the new imports and build classpath.

## What stays compatible

The package move does not change OD tables, network tables, project properties or
cost-file parameter keys. No model needs re-estimation solely because
of the package move.

Nodus 9.0 distributions use `nodus9.jar`, `nodus9.sh` / `nodus9.bat`, and the
`Nodus9` installation directory. Preferences are stored in `.nodus9.properties`
in the user's home directory.

## Why there are no deprecated package aliases

Modal plugins exchange mutable lists of `Path` and `PathsForMode` objects. Empty
subclasses cannot preserve both their old generic signatures and their original
inheritance relationships. Keeping binary compatibility would require data and
method adapters at the plugin boundary. Nodus 9.0 instead makes the package change
explicit and keeps one implementation and one extension API.

For the built-in estimator and its input conventions, see the
[modal-choice estimation guide](modal-choice-estimation.md).
