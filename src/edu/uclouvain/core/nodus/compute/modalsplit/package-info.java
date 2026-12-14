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

/**
 * Modal-choice models, numerical parameter estimation and the standalone estimation dialog.
 *
 * <p>The assignment-time extension point is {@link
 * edu.uclouvain.core.nodus.compute.modalsplit.ModalSplitMethod}. Routing supplies available
 * alternatives as {@link edu.uclouvain.core.nodus.compute.modalsplit.PathsForMode} groups of
 * mutable {@link edu.uclouvain.core.nodus.compute.modalsplit.Path} objects. A model updates their
 * modal and route shares. A worker uses its own cloned method, initializes its commodity group and
 * reuses it for that group's OD records. Choice does not rewrite physical route costs.
 *
 * <p>The built-in models share availability conventions but use distinct parameters:
 *
 * <ul>
 *   <li>{@link edu.uclouvain.core.nodus.compute.modalsplit.MultinomialLogit} uses a modal intercept
 *       and common or mode-specific cost coefficients, with softmax probabilities.
 *   <li>{@link edu.uclouvain.core.nodus.compute.modalsplit.MultinomialProbit} uses the same utility
 *       form with independent normal errors of variance one and joint multinomial probabilities.
 *   <li>{@link edu.uclouvain.core.nodus.compute.modalsplit.Proportional} uses inverse adjusted
 *       cost, with positive modal factors and the reference factor fixed at one.
 * </ul>
 *
 * <p>When a group has no parameters for the selected logit or probit model, assignment warns once
 * and uses {@code V = -C}, with cost factor one and zero constants. Default MNL retains its former
 * modal probabilities and exponential route allocation; default probit uses the same utility and
 * route allocation with normal modal-choice errors. Saved models use their selected utility
 * specification and inverse-cost route allocation. Incomplete saved coefficients remain errors;
 * defaults are never written into cost files.
 *
 * <p>The numerical estimators consume cost/quantity matrices in {@code [OD row][mode column]}
 * order. Their reference arguments are zero-based column indices, whereas
 * routing, observed-table mappings and exported parameters use Nodus mode IDs. Quantities are
 * frequency weights. Unavailable alternatives require zero observed quantity; the retained choice
 * sets must jointly identify finite coefficients. See the estimator classes for validation,
 * statistical assumptions, uncertainty and cooperative cancellation contracts. Logit and probit
 * estimation defaults to a common cost coefficient. The Conditional cost coefficients checkbox
 * controls whether one cost slope is fitted per group or per mode. If the cost file defines
 * duration functions, logit and probit can fit a shared or mode-specific transit-time slope.
 * Generalized-cost estimation instead applies a common slope to monetary cost plus a
 * nonnegative value of time multiplied by duration. The value of time can be shared or
 * mode-specific. Both specifications support complete or moving duration in seconds or hours.
 * Cost, time, and generalized cost support the identity, natural-log and fitted Box–Cox
 * transformations. Box–Cox exponents are shared across modes. Cost
 * and separate time slopes are bounded above by zero. Proportional choice fits modal factors and
 * uses the inverse of adjusted cost on the selected transformation scale. In a joint commodity
 * fit, Logit and Probit keep group-specific modal constants and share slopes and any fitted
 * exponents and values of time. Joint Proportional shares its modal factors and fitted exponent.
 *
 * <p>{@link edu.uclouvain.core.nodus.compute.modalsplit.LogitCalibration} connects these numerical
 * APIs to a project: it reads observed modal matrices, builds scratch demand, routes once per
 * mode/means, retains the cheapest admissible modal costs and their durations, and fits the
 * commodity groups separately or jointly. Scratch tables are removed on close; routing does not
 * publish scenario result tables. After all groups succeed, coefficients and optional pivots go to
 * the named database table.
 * The source file supplies transport costs. The output receives the {@code @paramTable} pointer in
 * a separate copy when a destination is entered, or in the source file when the field is blank.
 * The parameter table and HTML report are named after the output file. Existing destination files
 * and parameter tables require confirmation before replacement. The keep option preserves the
 * destination's cost definitions and updates the estimation settings above its table pointer.
 * Older cost files with embedded coefficients remain readable when they have no table pointer.
 *
 * <p>{@link edu.uclouvain.core.nodus.compute.modalsplit.ModalChoiceEstimationDlg} owns the Swing
 * workflow and its background worker. Parameter estimation and assignment are separate operations;
 * estimation never changes the demand selected for a later assignment. Historical names beginning
 * with {@code LogitCalibration} now cover all three supported estimation methods.
 */
package edu.uclouvain.core.nodus.compute.modalsplit;
