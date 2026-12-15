/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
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

package edu.uclouvain.core.nodus.compute.modalsplit.gui;

import com.bbn.openmap.Environment;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.compute.modalsplit.ModalTransform;
import java.awt.Dimension;
import javax.swing.JLabel;

/**
 * Displays the probability and systematic utility actually fitted by the selected modal model.
 *
 * <p>Only available modes enter the probability formulas. Probit assumes independent N(0,1) errors,
 * so its joint choice probability is a one-dimensional normal integral. Symbol definitions belong
 * to the tooltip; the visible content contains only equations. All models reserve the same space to
 * keep the dialog stable when the method or pivot selection changes.
 *
 * <p>Proportional choice uses inverse weights with denominators {@code k*C} or {@code k*ln(C)}
 * depending on the cost transformation. The reference factor is one. When pivots are selected,
 * the weights include the multiplicative {@code exp(delta)} adjustment.
 *
 * <p>This is a presentation component with no estimation state or file access. Construct it and
 * change its method on the Swing event thread. Localized tooltips define the symbols; changing the
 * method preserves a preferred size large enough for every supported formula.
 */
final class ModalChoiceFormula extends JLabel {
  private static final long serialVersionUID = -9180100579347799093L;
  private static final String PIVOT = "&#948;<sub>i,o,d,g</sub>";
  private static final String LOGIT =
      "P<sub>i</sub> = exp(V<sub>i</sub>) / " + "&#8721;<sub>j&#8712;A</sub> exp(V<sub>j</sub>)";
  private static final String PROBIT =
      "P<sub>i</sub> = &#8747;<sub>&#8722;&#8734;</sub><sup>+&#8734;</sup>"
          + " &#966;(z) &#8719;<sub>j&#8712;A, j&#8800;i</sub>"
          + " &#934;(z + V<sub>i</sub> &#8722; V<sub>j</sub>) dz";

  private static final String PROPORTIONAL =
      "P<sub>i</sub> = (k<sub>i</sub>C<sub>i</sub>)<sup>&#8722;1</sup> / "
          + "&#8721;<sub>j&#8712;A</sub> (k<sub>j</sub>C<sub>j</sub>)<sup>&#8722;1</sup>";
  private static final String PROPORTIONAL_WITH_PIVOT =
      "P<sub>i</sub> = [exp("
          + PIVOT
          + ") / (k<sub>i</sub>C<sub>i</sub>)] / "
          + "&#8721;<sub>j&#8712;A</sub> [exp(&#948;<sub>j,o,d,g</sub>) / "
          + "(k<sub>j</sub>C<sub>j</sub>)]";

  ModalChoiceFormula() {
    Dimension size = new Dimension();
    for (String method : new String[] {"Proportional", "MNP", "MNL"}) {
      for (boolean pivots : new boolean[] {false, true}) {
        for (boolean conditional : new boolean[] {true, false}) {
          for (boolean fixedVot : new boolean[] {false, true}) {
            setMethod(method, pivots, NodusC.MAXMM - 1, conditional,
                ModalTransform.BOX_COX, !"Proportional".equals(method), ModalTransform.BOX_COX,
                false, false, false, fixedVot);
            Dimension preferred = getPreferredSize();
            size.width = Math.max(size.width, preferred.width);
            size.height = Math.max(size.height, preferred.height);
          }
        }
      }
    }
    setMethod("MNL", false, 1);
    setPreferredSize(size);
  }

  /**
   * Updates the equations and their localized symbol definitions.
   *
   * @param method short built-in model name, MNL, MNP or Proportional
   * @param pivots whether bounded OD/group utility pivots are selected
   * @param referenceMode numeric ID of the selected reference mode
   */
  void setMethod(String method, boolean pivots, int referenceMode) {
    setMethod(method, pivots, referenceMode, true);
  }

  /** Displays a shared beta or mode-specific beta_i for logit/probit. */
  void setMethod(String method, boolean pivots, int referenceMode, boolean conditional) {
    setMethod(method, pivots, referenceMode, conditional, !"Proportional".equals(method),
        false, false, false);
  }

  void setMethod(String method, boolean pivots, int referenceMode, boolean conditional,
      boolean logCost, boolean withTime, boolean logTime, boolean conditionalTime) {
    setMethod(method, pivots, referenceMode, conditional, ModalTransform.fromLog(logCost),
        withTime, ModalTransform.fromLog(logTime), conditionalTime);
  }

  void setMethod(String method, boolean pivots, int referenceMode, boolean conditional,
      ModalTransform costTransform, boolean withTime, ModalTransform timeTransform,
      boolean conditionalTime) {
    setMethod(method, pivots, referenceMode, conditional, costTransform, withTime, timeTransform,
        conditionalTime, false, false);
  }

  void setMethod(String method, boolean pivots, int referenceMode, boolean conditional,
      ModalTransform costTransform, boolean withTime, ModalTransform timeTransform,
      boolean conditionalTime, boolean generalizedCost, boolean hours) {
    setMethod(method, pivots, referenceMode, conditional, costTransform, withTime, timeTransform,
        conditionalTime, generalizedCost, hours, false);
  }

  void setMethod(String method, boolean pivots, int referenceMode, boolean conditional,
      ModalTransform costTransform, boolean withTime, ModalTransform timeTransform,
      boolean conditionalTime, boolean generalizedCost, boolean hours, boolean fixedVot) {
    final boolean probit = "MNP".equals(method);
    final boolean proportional = "Proportional".equals(method);
    final boolean separateVot = fixedVot && withTime && !generalizedCost && !proportional
        && (costTransform != ModalTransform.NONE || timeTransform != ModalTransform.NONE);
    final String costSymbol = fixedVot && !separateVot ? "G" : "C";
    final String cost = variable(costSymbol, "i", costTransform);
    final boolean sharedCost = conditional || generalizedCost;
    final String beta = "&#945;<sub>i</sub> + &#946;" + (sharedCost ? "" : "<sub>i</sub>") + " ";
    String definition = "";
    String utility = proportional
        ? "&#8722;ln(k<sub>i</sub>) &#8722; ln(" + cost + ")"
        : beta + cost;
    if (fixedVot && !separateVot) {
      definition = "G<sub>i</sub> = C<sub>i</sub> + &#952;<sub>i</sub> T<sub>i</sub>";
    } else if (separateVot) {
      utility = beta + "[" + cost + " + &#952;<sub>i</sub> d<sub>C</sub> H<sub>i</sub>]";
      String derivative = switch (costTransform) {
        case NONE -> "1";
        case LOG -> "1 / C<sub>*</sub>";
        case BOX_COX -> "C<sub>*</sub><sup>&#955;<sub>C</sub> &#8722; 1</sup>";
      };
      String normalizedTime = "T<sub>i</sub> / T<sub>*</sub>";
      String timeEffect = timeTransform == ModalTransform.NONE ? "T<sub>i</sub>"
          : "T<sub>*</sub> " + transform(normalizedTime, "T", timeTransform);
      definition = "d<sub>C</sub> = " + derivative + ",&nbsp;&nbsp; H<sub>i</sub> = " + timeEffect;
    } else if (generalizedCost) {
      String generalized = "C<sub>i</sub> + &#952;"
          + (conditionalTime ? "" : "<sub>i</sub>") + " T<sub>i</sub>";
      utility = "&#945;<sub>i</sub> + &#946; " + (costTransform == ModalTransform.NONE
          ? "(" + generalized + ")" : transform(generalized, "G", costTransform));
    } else if (!proportional && withTime) {
      utility += " + &#947;" + (conditionalTime ? "" : "<sub>i</sub>") + " "
          + variable("T", "i", timeTransform);
    }
    if (pivots) {
      utility += " + " + PIVOT;
    }
    utility += proportional ? ",&nbsp;&nbsp; k<sub>r</sub> = 1"
        : ",&nbsp;&nbsp; &#945;<sub>r</sub> = 0";
    if (pivots) {
      utility += ",&nbsp;&nbsp; &#948;<sub>" + referenceMode + ",o,d,g</sub> = 0";
    }
    String probability = probit ? PROBIT : LOGIT;
    if (proportional) {
      probability = (pivots ? PROPORTIONAL_WITH_PIVOT : PROPORTIONAL)
          .replace("C<sub>i</sub>", cost)
          .replace("C<sub>j</sub>", variable(costSymbol, "j", costTransform));
    }
    setText(
        "<html><table cellpadding='2'><tr><td>" + probability + "</td></tr><tr><td>"
            + "V<sub>i</sub> = " + utility + "</td></tr>"
            + (definition.isEmpty() ? "" : "<tr><td>" + definition + "</td></tr>")
            + "</table></html>");
    String tooltip;
    if (proportional) {
      tooltip =
          Environment.getI18n()
              .get(
                  ModalChoiceFormula.class,
                  "tooltip.proportional",
                  "<html>A: available modes; C: cheapest admissible modal cost; r: reference mode."
                      + "<br>k: positive modal cost adjustment factor; the reference factor is one."
                      + "<br>The inverse-cost exponent is fixed at -1.</html>");
    } else if (generalizedCost && !fixedVot) {
      tooltip = Environment.getI18n().get(ModalChoiceFormula.class,
          hours ? "tooltip.generalizedHours" : "tooltip.generalizedSeconds",
          "<html>C: monetary cost of the cheapest admissible modal route."
              + "<br>T: selected route duration in " + (hours ? "hours" : "seconds") + "."
              + "<br>Beta: shared generalized-cost coefficient bounded above by zero."
              + "<br>Theta: nonnegative value of time in cost units per "
              + (hours ? "hour" : "second") + ".</html>");
    } else {
      tooltip =
          Environment.getI18n()
              .get(
                  ModalChoiceFormula.class,
                  (probit ? "tooltip.probit" : "tooltip.logit") + (sharedCost ? "" : ".specific"),
                  "<html>A: available modes; C: cheapest admissible modal cost; r: reference mode."
                      + "<br>V: systematic utility; alpha: modal intercept; "
                      + (sharedCost
                          ? "beta: shared cost coefficient."
                          : "beta_i: mode-specific cost coefficient.")
                      + (probit
                          ? "<br>phi and Phi: standard-normal density and cumulative distribution."
                              + "<br>Utility errors are independent N(0,1)."
                          : "")
                      + "</html>");
    }
    if (fixedVot) {
      String fixedTooltip = Environment.getI18n().get(ModalChoiceFormula.class,
          hours ? "tooltip.fixedVotHours" : "tooltip.fixedVotSeconds",
          "<br>Theta_i: fixed VOT from the cost file, converted to cost units per "
              + (hours ? "hour" : "second") + ". T_i: selected route duration in the same unit.");
      if (separateVot) {
        fixedTooltip += Environment.getI18n().get(ModalChoiceFormula.class,
            "tooltip.fixedVotReferences",
            "<br>C* and T*: geometric means of positive costs and durations in the fit."
                + " The cost-time trade-off equals the supplied VOT at these references.");
      }
      tooltip = tooltip.replace("</html>", fixedTooltip + "</html>");
    } else if (!proportional && withTime) {
      String timeTooltip = Environment.getI18n().get(ModalChoiceFormula.class,
          conditionalTime ? "tooltip.time" : "tooltip.time.specific",
          "<br>T: selected duration of the cheapest admissible modal route."
              + (conditionalTime ? " Gamma: shared transit-time coefficient."
                  : " Gamma_i: mode-specific transit-time coefficient."));
      tooltip = tooltip.replace("</html>", timeTooltip + "</html>");
    }
    if (costTransform == ModalTransform.BOX_COX
        || (!generalizedCost && withTime && timeTransform == ModalTransform.BOX_COX)) {
      String boxCoxTooltip = Environment.getI18n().get(ModalChoiceFormula.class, "tooltip.boxCox",
          "<br>Box–Cox: (x^lambda - 1) / lambda, with ln(x) at lambda = 0."
              + "<br>Each selected variable has its own exponent shared across modes.");
      tooltip = tooltip.replace("</html>", boxCoxTooltip + "</html>");
    }
    if (pivots) {
      String pivotTooltip =
          Environment.getI18n()
              .get(
                  ModalChoiceFormula.class,
                  "tooltip.pivot",
                  "<br>delta: bounded utility pivot for mode i, origin o, destination d and"
                      + " commodity group g; the reference mode's pivot is zero.");
      tooltip = tooltip.replace("</html>", pivotTooltip + "</html>");
    }
    setToolTipText(tooltip);
  }

  private static String variable(String symbol, String index, ModalTransform transform) {
    return transform(symbol + "<sub>" + index + "</sub>", symbol, transform);
  }

  private static String transform(String expression, String symbol, ModalTransform kind) {
    switch (kind) {
      case LOG:
        return "ln(" + expression + ")";
      case BOX_COX:
        return "BC(" + expression + ", &#955;<sub>" + symbol + "</sub>)";
      default:
        return expression;
    }
  }

}
