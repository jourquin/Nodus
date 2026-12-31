# Modal-choice estimation in Nodus

Nodus 9.2 estimates freight modal choice from observed origin–destination (OD) quantities and
network routes. The built-in methods are Multinomial logit (MNL), Multinomial probit (MNP), and
Proportional. A fit can supply an assignment with behavioral parameters and optional base-year
corrections. The formula preview shows the specification selected in the dialog.

See the [demo workflow](https://github.com/jourquin/Nodus/blob/master/demo/MLogit/README.md) for a runnable example and the
[plugin migration guide](modal-choice-migration.md) for information on custom assignment methods.

## Estimate modal choice

Open **Project > Modal choice estimation** or press **F3**. The **Data and routing** tab sets the
inputs and outputs. The **Model specification** tab sets the statistical model and optional outputs.
**Estimate** is available from either tab. The main window shows progress and supports
cancellation after the dialog closes.

| Data and routing setting | Effect |
| --- | --- |
| **Source cost functions** | Select the project `.costs` file used to compute routes, monetary costs and any transit times. |
| **Destination cost functions (optional)** | Choose which cost file will receive the table link and estimation settings. A blank field targets the source. |
| **Merged OD table (optional)** | Save the sum of the input modal tables by commodity group, origin and destination for use as assignment demand. The merge drops the OD class and uses the source quantities before any calibration exclusions. |
| **Route-cost computation** | Choose **Fast multi-flow** (default) or **Exact multi-flow** to compute the modal route inputs. The method on the second tab determines the statistical model. |
| **Maximum detour ratio** | Limit admissible route length relative to the shortest path between the origin and destination. The default of 0 leaves the detour unlimited. |
| **Worker threads** | Set the worker budget. The default uses the available core count. |
| **Observed modal matrices** | Use **Add mode** or **Remove mode** to set the alternatives. Select a mode row and choose its observed matrix under **OD table for selected mode**. |
| **Reference mode** | In Logit or Probit its intercept is fixed at zero. In Proportional its cost factor is fixed at one. With pivots its correction is also fixed at zero. |

Each observed matrix needs `grp`, `org`, `dst` and `qty` columns. An optional `class` column
defaults to zero. Missing rows and SQL NULL quantities count as zero. Duplicate records are
summed. Use consistent quantity units across modes.

Calibration uses the cheapest admissible
route per OD pair and mode, from one search per mode and means without cost markup. It uses base
cost functions and any applicable commodity and OD-class overrides. The estimator handles
static, unimodal alternatives with finite, positive route costs. A route using more than one
transport mode is an error. When a mode has zero observed quantity and no admissible route,
it is omitted from that record's choice set. When a mode has positive observed quantity but
no admissible route, the whole group–origin–destination–class record is excluded from fitting,
including any routable flows in the same record.

**Worker threads** sets the worker budget. In Logit and Probit, independent commodity groups and
the likelihood calculations for large fits can share those workers. The status shows how many
commodity groups have completed in separate estimation and indicates when a joint fit is running.

Enter a file name in **Destination cost functions (optional)** to save a calibrated copy in the
project folder. Nodus adds `.costs` if omitted. Leave the field blank to update the source file.
For an existing destination, **Keep and update params** preserves its cost definitions and updates
its estimation settings and `@paramTable` link. **Overwrite** copies the source definitions to
the destination. Both options save to the destination's parameter table. Nodus asks before
replacing an existing table. Estimation always uses the selected source file to fit the model.

If the optional merged OD table already exists, choose **Cancel** to return to the
dialog, **Overwrite** to replace it, or **Skip merging** to estimate and save the model without
changing the table. The merged table name must differ from the input tables and the parameter
table. Estimation leaves the scenario's existing demand selection and assignment settings in place.

## Choose a model specification

| Specification | Logit | Probit | Proportional |
| --- | --- | --- | --- |
| Monetary cost alone | Yes | Yes | Yes |
| Separate fitted cost and transit-time terms | Yes | Yes | — |
| Generalized cost with estimated VOT | Yes | Yes | — |
| Generalized cost with fixed VOT | Yes | Yes | Via **Use exogenous VOT values** |
| Separate transformed terms with fixed VOT anchored at reference values | Yes | Yes | — |
| Joint commodity groups, pivots, and elasticity reports | Yes | Yes | Yes |

The initial method is **Multinomial logit**. For Logit and Probit, systematic utility
determines choice probabilities among available modes. Logit uses softmax probabilities
$P_i=e^{V_i}/\sum_{j\in A} e^{V_j}$, where $A$ is the available choice set. Probit models
the probability that $V_i+\varepsilon_i$ is greatest, with independent standard-normal
errors. With several modes Nodus evaluates the joint choice probability numerically.
The numerical scale of Logit and Probit coefficients differs with the error distribution.

### Commodity-group estimation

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

When both variables are used, $V_i=\alpha_i+\beta_i f_C(C_i)+\gamma_i f_T(T_i)$.
The cost-only model drops the time term. In the dialog, **Include transit time** starts cleared.
When both variables are untransformed and the cost slope is nonzero, the implied value of time
is $\gamma_i/\beta_i$. With transformations it is the ratio of marginal utility effects,
$\gamma_i f_T'(T_i)/(\beta_i f_C'(C_i))$, and can vary with cost and duration.

Each mode uses the duration of its cheapest admissible route. Clear **Moving time only** for
the full duration, including loading, unloading and other route operations. Check it to use time
on movement links alone. **Use hours** divides the selected duration by 3,600. With the box
cleared, the estimator uses seconds. Both boxes start cleared. The selected unit applies before
transformation.

The cost and transit-time menus offer **No transform**, **Ln transform**, and **Box–Cox
transform**. Separate cost and time terms can use different transforms. Box–Cox evaluates
`(x^λ − 1) / λ`, with `ln(x)` at `λ = 0`. The **Box–Cox λ range** lets you choose symmetric
bounds from `[−2, +2]` through `[−6, +6]` in unit steps. The default is `[−4, +4]`. Nodus
fits one λ per transformed variable, shared across modes. Ln and Box–Cox
require positive inputs. Untransformed transit time can be zero.
The initial Logit and Probit transforms are **Ln transform** for cost and **No transform**
for time. The range selector is enabled when a transform in use is Box–Cox.

### Generalized cost

**Generalized cost specification** is visible for all methods. It is enabled for Logit and
Probit when the selected cost file contains transit-time functions. It starts cleared.
This specification adds the
value-of-time charge to monetary route cost as `C + θT`. It applies a common utility coefficient
to that amount, with the transformation selected in the adjacent dropdown. Choose **No transform**,
**Ln transform** (the default), or **Box–Cox transform**. For Box–Cox, Nodus fits one λ shared
across modes, using the **Box–Cox λ range**. The separate cost and time transforms and
**Include transit time** are disabled while generalized cost is selected.

The specification uses monetary cost functions without a separate cargo-time charge. The **Moving
time only** and **Use hours** checkboxes define `T` for the cheapest admissible monetary-cost
route. **Conditional transit-time coefficients** selects the value-of-time specification. Check
it for one shared `θ` across modes or clear it for one `θ` per mode. The lower
bound for `θ` is zero. Its units are cost units per selected time unit. For monetary costs
per tonne and **Use hours** selected, `θ` is in monetary units per tonne-hour.
It gives the same marginal cost–time trade-off throughout the model's domain when the
generalized-cost slope is nonzero, including with ln or Box–Cox.

### Proportional

Proportional uses a single cost variable. It fits positive modal cost factors with reference factor one
and weights proportional to `1/(k*f(C))`, where `f` is the chosen cost transformation.
Nodus divides each weight by the sum of the available modes' weights. **No transform**
is the initial choice. Ln and Box–Cox require the cost variable to exceed 1 so the inverse
weights stay positive. With pivots, each weight is multiplied by `exp(δ)` before normalization.

### Exogenous value of time

**Use exogenous VOT values** is enabled for Logit, Probit and Proportional when the source
cost file supplies transit-time functions and base VOT declarations. For example, `VOT.2.3`
supplies the rate for mode 2 and commodity group 3. A more specific `VOT.2,1.3` applies when
the cheapest route loads onto means 1. Commodity and global VOT values can provide fallbacks.
For example, the following declarations set progressively more specific rates.

```properties
VOT=0.25
VOT.3=0.35
VOT.2.3=0.40
VOT.2,1.3=0.50
```

In this example, mode 2 using means 1 in commodity group 3 receives 0.50. Other means of
mode 2 in group 3 receive 0.40. Nodus uses actual mode IDs as listed in the dialog.
Each available mode in a retained observation needs a finite, nonnegative rate. Specify rates
in the cost currency per tonne-hour. The monetary cost functions should contain the costs
before applying the VOT charge.

- In cost-only Logit and Probit, generalized-cost Logit and Probit, and Proportional, the
  selected cost transform applies to `C + θT`. In a bivariate Logit or Probit with both
  variables untransformed, this is equivalent to linking the time coefficient to the cost
  coefficient as `γ = βθ`.
- In bivariate Logit and Probit with a separate ln or Box–Cox transform on either variable,
  Nodus applies the selected common or mode-specific cost coefficient to
  `f(C) + θf′(C*)H(T)`.
  The reference cost `C*` and duration `T*` are geometric means of the positive costs
  and durations in each fit. For raw time, `H(T) = T`. For ln or Box–Cox time, Nodus
  applies the transform to `T/T*` and multiplies by `T*`. The implied VOT matches the
  supplied rate at the reference pair and generally varies away from it.

The preview shows the selected formula. Nodus converts the rates to the chosen time unit
and saves them and any reference values with the fitted parameters for assignment.
The checkbox starts cleared. Selecting it disables the fitted conditional time coefficient.
The rates come from base declarations, including applicable OD-class overrides.
For example, `VOT.2.3-4` applies to mode 2, group 3, and OD class 4.
Numbered scenario overrides are outside the estimation input. Fixed VOT is useful
when cost and time move together and the observed data give little leverage to separate
their marginal effects.

## Reports and assignment

### Read the parameter report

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

The coverage diagnostics report quantities and record counts before routing exclusions.
**Excluded quantity** covers all flows discarded with an excluded record. **Unroutable
quantity** covers the observed flow on modes with no admissible route. **Other excluded
quantity** covers the routable flow on those same records. Check coverage when comparing
fits with different routing settings. When no usable records remain, Nodus writes a
diagnostic report and keeps the existing model parameters.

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
The estimated zero is a boundary result. With separate cost and time terms, it can indicate
that the data provide too little independent variation to identify both effects.

### Read the elasticity report

Select **Compute elasticities** on the **Model specification** tab to save cost and
transit-time matrices in a separate `<name>_elasticities.html` file beside
`<name>_params.html`. The option starts cleared. The two reports link to each other.
Rows identify the responding mode and
columns identify the mode whose attribute increases. Diagonal entries are own
elasticities and other entries are cross elasticities. A value of −0.8 means that
a 1% increase in the column's attribute reduces predicted demand for the row's
mode by approximately 0.8%.

Nodus aggregates the quantity responses over retained OD records using observed
total demand, then divides by predicted modal demand. It reports each commodity
group and, for multiple groups, the pooled response. Routes, choice sets, total
demand, fitted parameters, fixed VOT rates and any transformation reference values
are held fixed. Specifications without a transit-time effect give zero responses
to transit time at fixed monetary cost. The elasticity changes one mode's input
wherever that mode is available. The response describes modal substitution at the
fitted baseline and excludes route switching and changes in total freight demand.

When pivots are included, Nodus evaluates the same fitted cost and time effects at the
pivot-adjusted modal shares. It holds the pivots fixed during the change. For Logit,
the own elasticity in a single OD record contains the factor $1-P_i$, while a cross
elasticity with respect to mode $j$ contains the factor $-P_j$. Pivots therefore
affect both the individual responses and the modal demand weights used to aggregate
them. They can either raise or lower the magnitudes in the pooled report.

The behavioral elasticities describe the response around the unadjusted model's
predictions. The pivoted elasticities describe local changes around the calibrated
base year. For a substantially different network, service, or forecast year, compare
assignments with and without the stored pivots. A strong negative correction for a
mode with little or no observed base-year traffic can damp its response to a new
competitive service. Smaller elasticities alone provide no evidence of improved
forecasts.

### Use the saved model in assignment

To use the estimates, select the updated cost file in the assignment dialog. Its parameter table
selects and locks the embedded modal method automatically. Both fast and exact multi-flow
assignment use the saved coefficients, transformations, duration definition and units. Estimation
keeps the scenario's existing demand selection and assignment settings.

Automatic method selection uses the table's `@nodus.method` entry. User-defined plugins can also
use `@paramTable` with their own parameter keys. If their table has no `@nodus.method` entry, the
modal-method selector stays available and the plugin can be selected manually. Embedded methods
still validate their required method metadata when loading parameters for an assignment.

Groups without parameters for the selected embedded Logit or Probit model use
`V = -C` (cost factor 1, modal constants 0), after one warning per assignment.
For MNL, this preserves the earlier modal and exponential route shares. Probit
uses the same fallback utility with independent normal errors. Nodus uses defaults only at
assignment time and gives precedence to saved coefficients. Incomplete or invalid stored
coefficients remain errors.

### Show workflow diagnostics

The **Workflow diagnostics and saved parameters** section is hidden by default.
To include it, set the application-wide switch in `nodus.groovy` or the project's
`ProjectName.groovy` startup script:

```groovy
edu.uclouvain.core.nodus.NodusC.includeEstimationWorkflowDiagnostics = true
```

Set it to `false` to hide the section again. This switch does not hide parameter,
correlation, pivot-distribution or numerical-completion tables.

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

Pivots are off initially. For a joint commodity fit the behavioral sensitivities
are shared across groups, but the corrections are still specific to each group,
OD pair and mode. For the calibration method and an applied example, see the
[paper on calibrated OD modal choice](../papers/2026%20-%20Calibrated%20OD%20modal%20choice.pdf).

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
Use [Model performance indicators](../model-performance/model-performance.md) to compare
the assignment with reference modal quantities. Base-year fit measures describe how well
the calibrated assignment reproduces its reference flows. Testing forecasts calls for
reference data beyond the calibration sample.
