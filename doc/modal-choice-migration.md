# Modal-choice estimation and plugin migration in Nodus {#modal-choice-plugins-in-nodus-9.0}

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
Nodus does not load this backup and never overwrites an existing backup. Converted
plugins load immediately; subsequent project openings do not prompt again. Skipping
leaves the JAR unchanged and continues loading the project without that modal method.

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

The updated [MLogit example](../demo/MLogit/MLogit.java) and its compilation scripts
show the new imports and build classpath.

## What stays compatible

The package move does not change OD tables, network tables, project properties or
cost-file parameter keys. No model needs re-estimation solely because
of the package move.

## Estimate modal choice

Open **Project > Modal choice estimation**. In **Data and routing**, select the source cost
functions file. Select each mode row and use **OD table for selected mode** below the grid to
choose its observed matrix, then choose the reference mode. In **Model specification**, select
**Multinomial logit**, **Multinomial probit**, or **Proportional** and set its options.
**Estimate** is available from either tab.

Calibration uses the cheapest admissible
route per OD pair and mode, from one search per mode and means without cost markup. It uses base
cost functions and any applicable commodity and OD-class overrides.

**Worker threads** sets the worker budget. In Logit and Probit, independent commodity groups and
the likelihood calculations for large fits can share those workers. The status shows how many
commodity groups have completed in separate estimation and indicates when a joint fit is running.

Enter a file name in **Destination cost functions (optional)** to save a calibrated copy in the
project folder. Nodus adds `.costs` if omitted. Leave the field blank to update the source file.
For an existing destination, **Keep and update params** preserves its cost definitions and updates
its estimation settings and `@paramTable` link. **Overwrite** copies the source definitions to
the destination. Both options save to the destination's parameter table. Nodus asks before
replacing an existing table. Estimation always uses the selected source file to fit the model.

## Choose a model specification

**Commodity-group estimation** defaults to **Separate by group**. Choose **Joint across groups**
to fit all retained OD and commodity observations in one model. Each observation keeps its
original quantities, route costs, durations, and available modes.

- **Logit and Probit** share cost and transit-time coefficients, fitted Box–Cox exponents, and
  generalized-cost values of time across commodity groups. Each group has its own modal constants.
  The conditional checkboxes still control whether the sensitivities are common across modes
  or mode-specific. Each group needs observed demand in each selected mode to estimate its
  modal constants.
- **Proportional** shares the modal cost factors and any fitted Box–Cox exponent across groups.
  The reference factor remains one.

The joint report shows overall fit statistics and each group's contribution to the joint
likelihood. Shared values are saved under each fitted group's normal parameter keys for
assignment. Optional OD/group pivots are fitted after the joint behavioral model.

### Logit and Probit with separate cost and time terms

Use transportation cost on its own or select **Include transit time** to add a separate time term.
Nodus offers transit time when the source cost file defines time functions such as `mv@1,1`.
**Conditional cost coefficients** is checked by default and fits a cost coefficient common to all
modes. **Conditional transit-time coefficients** is unchecked by default and fits a time
coefficient for each mode. Check either option to share the coefficient across modes or clear
it for mode-specific coefficients. Mode-specific coefficients include the reference mode, whose
intercept is fixed at zero.

Each mode uses the duration of its cheapest admissible route. Clear **Moving time only** for
the full duration, including loading, unloading and other route operations. Check it to use time
on movement links alone. **Use hours** divides the selected duration by 3,600. With the box
cleared, the estimator uses seconds. The selected unit applies before transformation.

The cost and transit-time menus offer **No transform**, **Ln transform**, and **Box–Cox
transform**. Separate cost and time terms can use different transforms. Box–Cox evaluates
`(x^λ − 1) / λ`, with `ln(x)` at `λ = 0`. The **Box–Cox λ range** lets you choose symmetric
bounds from `[−2, +2]` through `[−6, +6]` in unit steps. The default is `[−4, +4]`. Nodus
fits one λ per transformed variable, shared across modes. Ln and Box–Cox
require positive inputs. Untransformed transit time can be zero.

### Generalized cost

**Generalized cost specification** is visible for all methods. It is enabled for Logit and
Probit when the selected cost file contains transit-time functions. This specification adds the
value-of-time charge to monetary route cost as `C + θT`. It applies a common utility coefficient
to that amount, with the transformation selected in the adjacent dropdown. Choose **No transform**,
**Ln transform** (the default), or **Box–Cox transform**. For Box–Cox, Nodus fits one λ shared
across modes, using the **Box–Cox λ range** below the checkbox.

The specification uses monetary cost functions without a separate cargo-time charge. The **Moving
time only** and **Use hours** checkboxes define `T` for the cheapest admissible monetary-cost
route. **Conditional transit-time coefficients** selects the value-of-time specification. Check
it for one shared `θ` across modes or clear it for one `θ` per mode. The lower
bound for `θ` is zero. Its units are cost units per selected time unit.

### Proportional

Proportional uses a single cost variable. It fits positive modal cost factors with reference factor one
and weights proportional to `1/(k*f(C))`, where `f` is the chosen cost transformation.
Ln and Box–Cox require the cost variable to exceed 1 so the inverse weights stay positive.

### Exogenous value of time

**Use exogenous VOT values** is enabled for Logit, Probit and Proportional when the source
cost file supplies transit-time functions and base VOT declarations. For example, `VOT.2.3`
supplies the rate for mode 2 and commodity group 3. A more specific `VOT.2,1.3` applies when
the cheapest route loads onto means 1. Commodity and global VOT values can provide fallbacks.
Each available mode in a retained observation needs a finite, nonnegative rate. Specify rates
in the cost currency per tonne-hour. The monetary cost functions should contain the costs
before applying the VOT charge.

- In cost-only Logit and Probit, generalized-cost Logit and Probit, and Proportional, the
  selected cost transform applies to `C + θT`. In a bivariate Logit or Probit with both
  variables untransformed, this is equivalent to linking the time coefficient to the cost
  coefficient as `γ = βθ`.
- In bivariate Logit and Probit with a separate ln or Box–Cox transform, Nodus fits
  `f(C) + θf′(C*)H(T)` with the selected common or mode-specific cost coefficient.
  The reference cost `C*` and duration `T*` are geometric means of the positive costs
  and durations in each fit. For raw time, `H(T) = T`. For ln or Box–Cox time, Nodus
  applies the transform to `T/T*` and multiplies by `T*`. The implied VOT matches the
  supplied rate at the reference pair and generally varies away from it.

The preview shows the selected formula. Nodus converts the rates to the chosen time unit
and saves them and any reference values with the fitted parameters for assignment.

## Reports and assignment

The output file records the estimation settings in English comments immediately above its
single `@paramTable=<table>` property. For example, `NodusEstimated.costs`
uses the `NodusEstimated_params` table and produces `NodusEstimated_params.html` in the project folder.
The table has `param_key`, `param_value` and `param_type` columns. Select **Display estimation
report in web browser** to open the report automatically after estimation. The standalone HTML
report contains per-group likelihoods, OD row counts, total quantity, baseline rho-square
measures, parameter estimates, standard errors and asymptotic t-statistics. Iteration counts
and AIC are reported for each fitted model. A correlation-of-coefficients table lists conventional covariance and
correlation for each estimated pair, on the reported coefficient scale. Fixed
parameters are omitted and pairs involving a cost coefficient at its zero bound
are flagged as curvature diagnostics. Proportional factors use delta-method covariance.
No pairwise equality tests are reported. These diagnostics describe the behavioral model before
optional pivot fitting. Standard errors use quantities as frequency weights, not robust or clustered
errors. Changing quantity units changes likelihoods and uncertainty. Fixed reference parameters
and coefficients at the zero bound have no t-statistic. BIC, robust covariance and bootstrap
diagnostics are omitted.

The report lists each fitted λ and flags any search bounds reached. Coefficient uncertainty is
conditional on the fitted exponents and values of time. Box–Cox searches reuse coefficients from
nearby successful trials. When VOT is estimated, generalized-cost Box–Cox first tries a bounded fit of λ,
the value of time and the other coefficients together. It uses the profile search when starting
points disagree or the joint result cannot be verified. The report names the method used.
For generalized cost, the report also
lists the estimated values of time and compares the fit with all values of time fixed at zero,
holding λ fixed for Box–Cox. With exogenous VOT, the report identifies the rates as fixed.
Logit and Probit constrain cost and separate transit-time coefficients
to be at most zero. If any of those coefficients or any generalized-cost value of time reaches
zero, Nodus saves the estimates and warns before opening the browser report.

Select **Compute elasticities** on the **Model specification** tab to save cost and
transit-time matrices in a separate `<name>_elasticities.html` file beside
`<name>_params.html`. The two reports link to each other. Rows identify the responding mode and
columns identify the mode whose attribute increases. Diagonal entries are own
elasticities and other entries are cross elasticities. A value of −0.8 means that
a 1% increase in the column's attribute reduces predicted demand for the row's
mode by approximately 0.8%.

Nodus aggregates the quantity responses over retained OD records using observed
total demand, then divides by predicted modal demand. It reports each commodity
group and, for multiple groups, the pooled response. Routes, choice sets, total
demand, fitted parameters and any estimated pivots are held fixed. Specifications
without a transit-time effect give zero responses to transit time at fixed cost.

To use the estimates, select the updated cost file in the assignment dialog. Its parameter table
selects and locks the embedded modal method automatically. Both fast and exact multi-flow
assignment use the saved coefficients, transformations, duration definition and units. Estimation
keeps the scenario's existing demand selection and assignment settings.

Automatic method selection uses the table's `@nodus.method` entry. User-defined plugins can also
use `@paramTable` with their own parameter keys. If their table has no `@nodus.method` entry, the
modal-method selector stays available and the plugin can be selected manually. Embedded methods
still validate their required method metadata when loading parameters for an assignment.

The **Workflow diagnostics and saved parameters** section is hidden by default.
To include it, set the application-wide switch in `nodus.groovy` or the project's
`ProjectName.groovy` startup script:

```groovy
edu.uclouvain.core.nodus.NodusC.includeEstimationWorkflowDiagnostics = true
```

Set it to `false` to hide the section again. This switch does not hide parameter,
correlation, pivot-distribution or numerical-completion tables.

If the optional merged OD table already exists, choose **Cancel** to return to the
estimation dialog, **Overwrite** to replace it, or **Skip merging** to estimate and save
the model without changing that table. Skipping applies to the current run; the entered
table name remains available for the next estimation.

## Estimate pivots

Selecting **Estimate pivots** adds bounded utility constants for nonreference modes at the
mode–origin–destination–commodity-group level. The behavioral coefficients are estimated first;
the pivots are then fitted against observed modal OD quantities using iterative log-ratio updates.
The reference mode's correction stays zero; the dialog's maximum absolute pivot defaults to 8
and can be changed before estimation. Pivot rows use `pivot.<mode>.<origin>.<destination>.<group>`;
the table stores the chosen bound in `@nodus.pivotMaxAbs`. Absent pivot keys are interpreted as
zero during assignment. For scenario assignments the stored constants stay fixed
while route costs, durations and behavioral utilities change. Re-estimating a table replaces its previous
rows after confirmation. Existing projects without `@paramTable` can still read legacy coefficient
keys from their cost files.

The HTML report presents two separate sections: **Behavioral layer** contains all
commodity groups' parameter estimates and correlations, followed by **Pivot calibration** with
their pivot diagnostics. If pivots were not requested, the second section states this.
When pivots are computed, each commodity group's pivot section includes their
distribution by nonreference mode: unweighted and observed-modal-quantity-weighted
medians, and percentages at the configured lower and upper bounds. Bound percentages
use two decimal places, and column headings show the actual bounds. All retained
mode–OD–group cells enter the unweighted distribution, including implicit zero
corrections and unavailable alternatives. Available cells and stored nonzero
corrections are counted separately. Weighted values are N/A when the mode has no
observed quantity; the weighted median is the first correction reaching 50% of
cumulative weight. OD classes are combined within each pivot cell.

The numerical-completion table distinguishes update-tolerance stops, iteration-limit
stops, and cells without an adjustable nonreference mode. It reports the iteration
range and median, final applied updates, remaining raw log-ratio updates, and
outward updates blocked by a bound. Remaining updates are recomputed using the
final constants. A small applied update at a bound does not imply zero discrepancy.
WAPE remains a post-assignment measure and is not calculated during modal estimation.

Groups without parameters for the selected embedded logit or probit model use
`V = -C` (cost factor 1, modal constants 0), after one warning per assignment.
For MNL, this preserves the earlier modal and exponential route shares. Probit
uses the same fallback utility with independent normal errors. Defaults are not
written to the cost file; saved log-cost coefficients continue to take precedence,
and incomplete or invalid saved coefficients remain errors.

Nodus 9.0 distributions use `nodus9.jar`, `nodus9.sh` / `nodus9.bat`, and the
`Nodus9` installation directory. Preferences are stored in `.nodus9.properties`
in the user's home directory.

## Why there are no deprecated package aliases

Modal plugins exchange mutable lists of `Path` and `PathsForMode` objects. Empty
subclasses cannot preserve both their old generic signatures and their original
inheritance relationships. Keeping binary compatibility would require data and
method adapters at the plugin boundary. Nodus 9.0 instead makes the package change
explicit and keeps one implementation and one extension API.

For the estimation architecture and input conventions, see
[the package documentation](../src/edu/uclouvain/core/nodus/compute/modalsplit/package-info.java).
