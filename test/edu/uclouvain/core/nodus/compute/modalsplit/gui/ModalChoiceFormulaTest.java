/*
 * Copyright (c) 1991-2026 Université catholique de Louvain
 * Center for Operations Research and Econometrics (CORE)
 * http://www.uclouvain.be
 *
 * This file is part of Nodus.
 * Nodus is free software: you can redistribute it and/or modify it under the terms of the GNU
 * General Public License as published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with this program.
 * If not, see http://www.gnu.org/licenses/.
 */

package edu.uclouvain.core.nodus.compute.modalsplit.gui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import edu.uclouvain.core.nodus.compute.modalsplit.ModalTransform;
import org.junit.jupiter.api.Test;

class ModalChoiceFormulaTest {
  @Test
  void formulaDisplaysTheSelectedCostSpecification() throws Exception {
    javax.swing.SwingUtilities.invokeAndWait(
        () -> {
          ModalChoiceFormula formula = new ModalChoiceFormula();
          for (String method : new String[] {"MNL", "MNP"}) {
            formula.setMethod(method, true, 4, false);
            assertTrue(formula.getText().contains("&#946;<sub>i</sub>"));
            assertTrue(formula.getText().contains("&#948;<sub>4,o,d,g</sub> = 0"));
            formula.setMethod(method, false, 4, true);
            assertFalse(formula.getText().contains("&#946;<sub>i</sub>"));
            formula.setMethod(method, false, 4, false, false, true, true, true);
            assertTrue(formula.getText().contains("&#946;<sub>i</sub> C<sub>i</sub>"));
            assertTrue(formula.getText().contains("&#947; ln(T<sub>i</sub>)"));
            formula.setMethod(method, false, 4, true, false, true, true, false);
            assertFalse(formula.getText().contains("&#946;<sub>i</sub>"));
            assertTrue(formula.getText().contains("&#947;<sub>i</sub> ln(T<sub>i</sub>)"));
            formula.setMethod(method, false, 4, true, ModalTransform.BOX_COX, false,
                ModalTransform.NONE, false, true, false);
            assertTrue(formula.getText().contains(
                "BC(C<sub>i</sub> + &#952;<sub>i</sub> T<sub>i</sub>, &#955;<sub>G</sub>)"));
            formula.setMethod(method, false, 4, true, ModalTransform.NONE, false,
                ModalTransform.NONE, true, true, false);
            assertTrue(formula.getText().contains("&#946; (C<sub>i</sub> + &#952; T<sub>i</sub>)"));
          }
          formula.setMethod("Proportional", false, 4, false);
          assertFalse(formula.getText().contains("&#946;"));
        });
  }

  @Test
  void formulaDisplaysFixedVotForCompositeAndSeparateTransforms() throws Exception {
    javax.swing.SwingUtilities.invokeAndWait(
        () -> {
          ModalChoiceFormula formula = new ModalChoiceFormula();
          formula.setMethod("Proportional", true, 4, true, ModalTransform.LOG, false,
              ModalTransform.NONE, false, false, false, true);
          assertTrue(formula.getText().contains("k<sub>j</sub>ln(G<sub>j</sub>)"));
          assertTrue(formula.getText().contains("G<sub>i</sub> = C<sub>i</sub> + &#952;"));
          formula.setMethod("MNL", false, 4, false, ModalTransform.NONE, true,
              ModalTransform.NONE, false, false, true, true);
          assertTrue(formula.getText().contains("&#946;<sub>i</sub> G<sub>i</sub>"));
          assertFalse(formula.getText().contains("&#947;"));
          formula.setMethod("MNP", true, 4, false, ModalTransform.LOG, true,
              ModalTransform.BOX_COX, false, false, true, true);
          assertTrue(formula.getText().contains("d<sub>C</sub> = 1 / C<sub>*</sub>"));
          assertTrue(formula.getText().contains("T<sub>*</sub> BC(T<sub>i</sub> / T<sub>*</sub>"));
          assertFalse(formula.getText().contains("&#947;"));
        });
  }
}
