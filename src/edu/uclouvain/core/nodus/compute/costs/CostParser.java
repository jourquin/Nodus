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

package edu.uclouvain.core.nodus.compute.costs;

import com.bbn.openmap.Environment;
import com.bbn.openmap.dataAccess.shape.DbfTableModel;
import com.bbn.openmap.dataAccess.shape.EsriGraphicList;
import com.bbn.openmap.layer.shape.NodusEsriLayer;
import com.bbn.openmap.omGraphics.OMGraphic;
import com.bbn.openmap.util.I18n;
import com.bbn.openmap.util.PropUtils;
import edu.uclouvain.core.nodus.NodusC;
import edu.uclouvain.core.nodus.NodusProject;
import edu.uclouvain.core.nodus.compute.real.RealLink;
import edu.uclouvain.core.nodus.compute.virtual.VirtualLink;
import edu.uclouvain.core.nodus.compute.virtual.VirtualNode;
import edu.uclouvain.core.nodus.database.JDBCUtils;
import java.text.MessageFormat;
import java.util.BitSet;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Properties;
import java.util.Set;
import java.util.Vector;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import parsii.eval.Expression;
import parsii.eval.Function;
import parsii.eval.Parser;
import parsii.eval.Scope;
import parsii.eval.Variable;
import parsii.tokenizer.ParseException;

/**
 * This cost parser is able to compute the cost of a virtual link given the cost functions written
 * in a "properties like" file. A cost parser is initialized for each group of commodities, OD class
 * and time slice and put in a queue. A series of CostParserWorkers, which number is equal to the
 * number of threads defined by the user at the assignment time, will run the cost parsers. <br>
 * Each parser caches formulas on first use and refreshes their variable bindings before subsequent
 * evaluations. The cache is private to that parser's group, class and time-slice context. <br>
 * The evaluation itself is performed using the "Parsii" mathematical expressions parser
 * (https://github.com/scireum/parsii). Example of a valid cost functions file: <br>
 * <br>
 * <br>
 * #----------------------------------------------------- <br>
 * # Cost functions <br>
 * #----------------------------------------------------- <br>
 * <br>
 * # Capacities of the vehicles <br>
 * AVGLOAD.2,1 = 100 <br>
 * AVGLOAD.4,1 = 20 <br>
 * # Can be overridden for a given group <br>
 * AVGLOAD.4,1.2 = 18 <br>
 * # Can be overridden of a scenario and a group <br>
 * 1.AVGLOAD.4,1.2 = 15 <br>
 * 1.AVGLOAD.4,1 = 25 <br>
 * <br>
 * # Personal Car Units ratios (can also be overridden for scenarios/groups <br>
 * PCU.2,1 = 1 <br>
 * PCU.4,1 = 2 <br>
 * <br>
 * # Variables <br>
 * speed = 15 <br>
 * a = 10 <br>
 * b = a <br>
 * <br>
 * # Group overridden variables <br>
 * speed.2 = 10 <br>
 * # Scenario overridden variables <br>
 * 2.speed = 11 <br>
 * # Scenario and group overridden variables <br>
 * 2.speed.1 = 12 <br>
 * <br>
 * # Cargo value of time in currency per tonne-hour for commodity group 1 <br>
 * VOT.2.1 = 0.04 <br>
 * VOT.2,3.1 = 0.02 <br>
 * # The mode/means value takes precedence over the mode value. Formulas use VOT. <br>
 * <br>
 * # Restrict virtual means on real links with a given MODE and MEANS. <br>
 * ALLOWED_MEANS.3,2 = 2 <br>
 * # Permit both means on those links for group 32 and OD class 1. <br>
 * ALLOWED_MEANS.3,2.32-1 = 1,2 <br>
 * # Scenario overrides use the same syntax and precedence as variables. <br>
 * 2.ALLOWED_MEANS.3,2.32-1 = 2 <br>
 * # Without a declaration, all means from 1 to the real link MEANS are available. <br>
 * # Values above the real link MEANS are invalid. <br>
 * <br>
 * #- Functions ----------------------------------------- <br>
 * <br>
 * # load.ModeMeans <br>
 * ld.2,1 = 100 <br>
 * ld.4,1 = 120 <br>
 * <br>
 * # unload.ModeMeans <br>
 * ul.2,1 = 100 <br>
 * ul.4,1 = 120 <br>
 * <br>
 * # transit.ModeMeans <br>
 * tr.1,1 = 0 <br>
 * tr.4,1 = 0 <br>
 * <br>
 * # tranship.FromModeMeans-ToModeMeans <br>
 * tp.2,1-4,1 = 10 <br>
 * tp.4,1-2,1 = 10 <br>
 * <br>
 * # Service-related functions <br>
 * # Constrain all means of mode 3 to the defined services <br>
 * SERVICELINES.3,-1 = true <br>
 * VALUE_OF_TIME = 0.05 <br>
 * SWITCH_COST = 0.2 <br>
 * DWELL_TIME = 600 <br>
 * HOURS_PER_YEAR = 52 * 7 * 24 <br>
 * <br>
 * # Stop cost and duration for means 1 and 2 <br>
 * stp.3,1 = VALUE_OF_TIME * DWELL_TIME / 3600 <br>
 * stp.3,2 = VALUE_OF_TIME * DWELL_TIME / 3600 <br>
 * stp@3,1 = DWELL_TIME <br>
 * stp@3,2 = DWELL_TIME <br>
 * <br>
 * # Switch between services using the same mode and means <br>
 * sw.3,1-3,1 = SWITCH_COST + VALUE_OF_TIME * HOURS_PER_YEAR / (2 * FREQUENCY) <br>
 * sw@3,1-3,1 = HOURS_PER_YEAR * 3600 / (2 * FREQUENCY) <br>
 * <br>
 * # Switch from an electric service (means 2) to a diesel service (means 1) <br>
 * sw.3,2-3,1 = SWITCH_COST + VALUE_OF_TIME * HOURS_PER_YEAR / (2 * FREQUENCY) <br>
 * sw@3,2-3,1 = HOURS_PER_YEAR * 3600 / (2 * FREQUENCY) <br>
 * # FREQUENCY is the annualized frequency of the destination service. <br>
 * # Define sw.3,1-3,2 and sw@3,1-3,2 separately when the reverse switch is allowed. <br>
 * <br>
 * # moving.modeMeans <br>
 * mv.2,1 = speed*length <br>
 * mv.4,1 = speed*length+5 <br>
 * <br>
 * # Group overridden functions <br>
 * <br>
 * # removes the mv.2,1 for group 2 <br>
 * mv.2,1.2 = null <br>
 * # new function for ld.4,1 for group 2 <br>
 * ld.4,1.2 = 125 <br>
 * # new function for ld.4,1 for group 2 and scenario 3 <br>
 * 3.ld.4,1.2 = 135 <br>
 * <br>
 * # time/duration functions can also be defined using the same schema <br>
 * # These functions are not mandatory, and, if used, they must not be defined <br>
 * # for all the types of movements. <br>
 * # A time/duration function uses the '@' separator instead of a dot. <br>
 * # Example : 'ld.4,1=' is a loading cost function, while 'ld@4,1=' is a loading <br>
 * # duration function. <br>
 * # The computed values are stored in the PATHxx_HEADER tables, meaning that <br>
 * # 'save paths' must be checked for the assignment. <br>
 * # <br>
 * # For dynamic time dependent assignments, it is also possible to define specific <br>
 * # functions for each time slice. Therefore, 'txx.', 'x' being the time slice must be added <br>
 * # before de regular function. <br>
 * # Example = 't0.ld.4,1=' is a loading cost function for time slice 0. <br>
 * <br>
 * # Since Nodus 8 it is also possible to set non numeric variables, which names must start with a
 * '@'. <br>
 *
 * @author Bart Jourquin
 */
public class CostParser {

  private static I18n i18n = Environment.getI18n();
  private static final String ALLOWED_MEANS = NodusC.VARNAME_ALLOWED_MEANS;
  private static final Pattern ALLOWED_MEANS_KEY =
      Pattern.compile("(?:-?\\d+\\.)?(" + ALLOWED_MEANS + "\\.([1-9]\\d?),([1-9]\\d?))"
          + "(?:\\.\\d+)?(?:-\\d+)?");
  private static final String VOT_PREFIX = NodusC.VARNAME_VOT + ".";
  private static final Pattern SCOPED_VOT =
      Pattern.compile("(?:-?\\d+\\.)?" + NodusC.VARNAME_VOT
          + "\\.((\\d{1,2})(?:,(\\d{1,2}))?)\\.(\\d{1,2})(?:-\\d+)?");
  private static final Pattern GENERIC_VOT =
      Pattern.compile(NodusC.VARNAME_VOT + "(?:\\.(\\d+))?(?:-\\d+)?");

  /**
   * Copies the value-of-time declarations available to base-cost routing.
   *
   * @param costs source cost functions
   * @return generic and scoped VOT declarations, excluding numbered scenario overrides
   */
  public static Properties baseValueOfTimeProperties(Properties costs) {
    return baseValueOfTimeProperties(costs, -1);
  }

  /**
   * Copies the base VOT declarations that can apply to one commodity group.
   *
   * @param costs source cost functions
   * @param group commodity group, or -1 for all groups
   * @return the applicable VOT declarations, including generic fallbacks
   */
  public static Properties baseValueOfTimeProperties(Properties costs, int group) {
    Properties rates = new Properties();
    String groupId = Integer.toString(group);
    for (String key : costs.stringPropertyNames()) {
      String base = key.startsWith("-1.") ? key.substring(3) : key;
      if (!base.startsWith(NodusC.VARNAME_VOT)) {
        continue;
      }
      Matcher generic = GENERIC_VOT.matcher(base);
      Matcher scoped = SCOPED_VOT.matcher(base);
      if ((generic.matches()
              && (group < 0 || generic.group(1) == null || groupId.equals(generic.group(1))))
          || (base.startsWith(VOT_PREFIX) && scoped.matches()
              && (group < 0 || groupId.equals(scoped.group(4))))) {
        rates.setProperty(key, costs.getProperty(key));
      }
    }
    return rates;
  }

  /**
   * Resolves a fixed VOT in monetary units per tonne-hour using base-cost precedence.
   *
   * @param rates VOT declarations
   * @param mode loading mode
   * @param means loading means
   * @param group commodity group
   * @param odClass OD class, or -1 without a class
   * @return the finite, nonnegative VOT for the route
   */
  public static double baseValueOfTime(Properties rates, int mode, int means, int group,
      int odClass) {
    String key = scopedVotKey(rates, -1, odClass, VOT_PREFIX + mode + "," + means + "." + group);
    if (key == null) {
      key = scopedVotKey(rates, -1, odClass, VOT_PREFIX + mode + "." + group);
    }
    String text = key != null ? rates.getProperty(key)
        : getMostSpecificValue(rates, NodusC.VARNAME_VOT, -1, group, odClass);
    if (text != null) {
      try {
        double value = Double.parseDouble(text);
        if (Double.isFinite(value) && value >= 0) {
          return value;
        }
      } catch (NumberFormatException invalid) {
        // Report the selected route's scope below.
      }
    }
    String scope = "mode " + mode + ", means " + means + ", commodity group " + group
        + ", OD class " + odClass;
    if (text == null) {
      throw new IllegalArgumentException("Missing exogenous VOT for " + scope);
    }
    throw new IllegalArgumentException(
        "Exogenous VOT for " + scope + " must be finite and nonnegative. Found: " + text);
  }

  /**
   * Return value used when the cost function formula cannot be parsed due to an error. In such a
   * case, the cause of the error is displayed.
   */
  public static final int PARSER_ERROR = -2;

  /** Return value used when no cost function was defined for a virtual link. */
  public static final int UNDEFINED_FUNCTION = -1;

  /**
   * Returns the value of a given variable.
   *
   * @param costFunctions The properties file that contains the variable.
   * @param varName Name of the variable to retrieve
   * @param scenario The scenario for which the variable must be retrieved.
   * @param group Group of goods for which the variable has to be retrieved
   * @param odClass OD class for which the variable has to be retrieved
   * @return Value of the variable, for the current scenario, group of goods and OD class, or NaN if
   *     not found.
   */
  public static double getValue(
      Properties costFunctions, String varName, int scenario, byte group, byte odClass) {
    double value = Double.NaN;

    // Is there a specific value for this scenario, group and od class?
    value =
        PropUtils.doubleFromProperties(
            costFunctions, scenario + "." + varName + "." + group + "-" + odClass, Double.NaN);
    if (!Double.isNaN(value)) {
      return value;
    }

    // Is there a specific value for this scenario and group?
    value =
        PropUtils.doubleFromProperties(
            costFunctions, scenario + "." + varName + "." + group, Double.NaN);
    if (!Double.isNaN(value)) {
      return value;
    }

    // Is there a specific value for this scenario and od class?
    value =
        PropUtils.doubleFromProperties(
            costFunctions, scenario + "." + varName + "-" + odClass, Double.NaN);
    if (!Double.isNaN(value)) {
      return value;
    }

    // Is there a specific value for this scenario?
    value = PropUtils.doubleFromProperties(costFunctions, scenario + "." + varName, Double.NaN);
    if (!Double.isNaN(value)) {
      return value;
    }

    // Is there a specific value for this group and od class?
    value =
        PropUtils.doubleFromProperties(
            costFunctions, varName + "." + group + "-" + odClass, Double.NaN);
    if (!Double.isNaN(value)) {
      return value;
    }

    // Is there a specific value for this od class?
    value = PropUtils.doubleFromProperties(costFunctions, varName + "-" + odClass, Double.NaN);
    if (!Double.isNaN(value)) {
      return value;
    }

    // Is there a specific value for this group?
    value = PropUtils.doubleFromProperties(costFunctions, varName + "." + group, Double.NaN);
    if (!Double.isNaN(value)) {
      return value;
    }

    // Is there a generic value ?
    value = PropUtils.doubleFromProperties(costFunctions, varName, Double.NaN);

    return value;
  }

  /** Returns {@link Double#NaN} for invalid divisions so the parser can surface a clear error. */
  private static double safeDivide(double numerator, double denominator) {
    if (denominator == 0.0) {
      return Double.NaN;
    }
    return numerator / denominator;
  }

  private byte classNum;

  /** Cost functions files. Normally a property file which extension is ".cost" */
  private Properties costFunctions;

  private int currentLayer = -1;

  private int currentRow = -1;

  private int currentType = VirtualLink.TYPE_MOVE;

  private String errorMessage = null;

  /** Expressions and their variable bindings are private to this parser/worker. */
  private final CostExpressionCache expressionCache = new CostExpressionCache();

  private byte groupNum;

  /** Allowed means by real link mode and MEANS, for the current scenario, group and class. */
  private BitSet[][] allowedMeans;

  /** Rows index the mode and slots index means. The extra slot is the mode-wide value. */
  private Double[][] scopedValueOfTime;
  private Double genericValueOfTime;

  private boolean hasMoveVariables = false;

  private boolean initialized = false;

  /**
   * Vector containing all the link field names (columns names in the corresponding dbfTableModel).
   */
  private Vector<String>[] linkFieldName;

  /** Links graphic lists used to store/retrieve/update volumes. */
  private EsriGraphicList[] links;

  /**
   * DbfTableModel (see OpenMap documentation for more details) containing the .dbf data of all the
   * link layers.
   */
  private DbfTableModel[] linksDbf = null;

  /** Nodus Link layers. */
  private NodusEsriLayer[] linksEsriLayer;

  /**
   * Vector containing all the node field names (columns names in the corresponding dbfTableModel).
   */
  private Vector<String>[] nodeFieldName;

  /**
   * DbfTableModel (see OpenMap documentation for more details) containing the .dbf data of all the
   * node layers.
   */
  private DbfTableModel[] nodesDbf = null;

  /** Nodus Node layers. */
  private NodusEsriLayer[] nodesEsriLayer;

  private String previousLayerVariableName;

  private NodusProject project = null;

  /** Scenario for which the costs must be computed. */
  private int scenario;

  /** For Parsii. */
  Scope scope = new Scope();

  private int timeSlice;

  /**
   * Initializes a new cost parser for a given group, class and time slice.
   *
   * @param costFunctions Cost functions that will be parsed.
   * @param project The Nodus project.
   * @param scenario The scenario ID.
   * @param groupNum The group of goods.
   * @param classNum The OD class.
   * @param timeSlice The time slice.
   */
  public CostParser(
      Properties costFunctions,
      NodusProject project,
      int scenario,
      byte groupNum,
      byte classNum,
      byte timeSlice) {
    this(costFunctions, project, scenario, groupNum, classNum, (int) timeSlice);
  }

  /**
   * Initializes a new cost parser for a given group, class and time slice.
   *
   * @param costFunctions Cost functions that will be parsed.
   * @param project The Nodus project.
   * @param scenario The scenario ID.
   * @param groupNum The group of goods.
   * @param classNum The OD class.
   * @param timeSlice The time slice.
   */
  @SuppressWarnings("unchecked")
  public CostParser(
      Properties costFunctions,
      NodusProject project,
      int scenario,
      byte groupNum,
      byte classNum,
      int timeSlice) {
    this.costFunctions = costFunctions;
    this.scenario = scenario;
    this.classNum = classNum;
    this.groupNum = groupNum;
    this.timeSlice = timeSlice;
    this.project = project;

    // Tell Parsii that it must be strict with unknown variable names
    scope.withStrictLookup(true);

    // Get the nodes and link layers
    nodesEsriLayer = project.getNodeLayers();
    linksEsriLayer = project.getLinkLayers();

    // Get the table models for nodes and links
    nodesDbf = new DbfTableModel[nodesEsriLayer.length];

    for (int i = 0; i < nodesEsriLayer.length; i++) {
      nodesDbf[i] = nodesEsriLayer[i].getModel();
    }

    linksDbf = new DbfTableModel[linksEsriLayer.length];

    for (int i = 0; i < linksEsriLayer.length; i++) {
      linksDbf[i] = linksEsriLayer[i].getModel();
    }

    /* Get the links graphic lists, because each link contains a RealLink object,
     * used to store/retrieve/update volumes.
     */
    links = new EsriGraphicList[linksEsriLayer.length];

    for (int i = 0; i < linksEsriLayer.length; i++) {
      links[i] = linksEsriLayer[i].getEsriGraphicList();
    }

    /* All the numeric fields in the DbfTableModels are potential variables.
     * Create tables with the names of these variables
     */
    nodeFieldName = new Vector[nodesDbf.length];

    for (int i = 0; i < nodesDbf.length; i++) {
      nodeFieldName[i] = new Vector<>(nodesDbf[i].getColumnCount());

      for (int j = 0; j < nodesDbf[i].getColumnCount(); j++) {
        if (nodesDbf[i].getType(j) == DbfTableModel.TYPE_NUMERIC) {
          nodeFieldName[i].add(j, nodesDbf[i].getColumnName(j).toUpperCase());
        } else {
          nodeFieldName[i].add(j, null);
        }
      }
    }

    linkFieldName = new Vector[linksDbf.length];

    for (int i = 0; i < linksDbf.length; i++) {
      linkFieldName[i] = new Vector<>(linksDbf[i].getColumnCount());

      for (int j = 0; j < linksDbf[i].getColumnCount(); j++) {
        if (linksDbf[i].getType(j) == DbfTableModel.TYPE_NUMERIC) {
          linkFieldName[i].add(j, linksDbf[i].getColumnName(j).toUpperCase());
        } else {
          linkFieldName[i].add(j, null);
        }
      }
    }

    // Initialize the variables that represent the layers
    for (NodusEsriLayer element : nodesEsriLayer) {
      setVariable(element.getLayerVariableName(), 0.0);
    }

    for (NodusEsriLayer element : linksEsriLayer) {
      setVariable(element.getLayerVariableName(), 0.0);
    }

    if (initialiseAllowedMeans() && initialiseVariables() && initialiseValueOfTime()) {
      initialized = true;
    }

    registerFunctions();
  }

  /** Some user defined functions, such as volume-delay functions. */
  private void registerFunctions() {

    // Average of a series of numeric value
    // Example call ; AVG(1,3,8), that returns 4
    Parser.registerFunction(
        "AVG",
        new Function() {
          @Override
          public int getNumberOfArguments() {
            return -1;
          }

          @Override
          public double eval(List<Expression> args) {
            double avg = 0;
            if (args.isEmpty()) {
              return avg;
            }
            for (Expression e : args) {
              avg += e.evaluate();
            }
            return avg / args.size();
          }

          @Override
          public boolean isNaturalFunction() {
            return true;
          }
        });

    // BPR Volume delay function : 1 + beta * (VOLUME / CAPACITY)^alpha
    // Call BPR(VOLUME, CAPACITY, alpha, beta)
    Parser.registerFunction(
        "BPR",
        new Function() {
          @Override
          public int getNumberOfArguments() {
            return 4;
          }

          @Override
          public double eval(List<Expression> args) {

            double volume = args.get(0).evaluate();
            double capacity = args.get(1).evaluate();
            double alpha = args.get(2).evaluate();
            double beta = args.get(3).evaluate();
            double volumeOverCapacity = safeDivide(volume, capacity);

            double delay = 1 + beta * Math.pow(volumeOverCapacity, alpha);
            return delay;
          }

          @Override
          public boolean isNaturalFunction() {
            return true;
          }
        });

    // Conical (Spiess) Volume delay function :
    // 2 + sqrt(alpha^2 * (1-(VOLUME/CAPACITY))^2 + beta^2) - alpha*(1-(VOLUME/CAPACITY)) - beta)
    // with beta = (2*alpha-1)/(2*alpha-2)
    // Call CONICAL(VOLUME, CAPACITY, alpha)
    Parser.registerFunction(
        "CONICAL",
        new Function() {
          @Override
          public int getNumberOfArguments() {
            return 3;
          }

          @Override
          public double eval(List<Expression> args) {

            double volume = args.get(0).evaluate();
            double capacity = args.get(1).evaluate();
            double alpha = args.get(2).evaluate();
            double beta = safeDivide(2 * alpha - 1, 2 * alpha - 2);
            double x = safeDivide(volume, capacity);

            double delay =
                2
                    + Math.sqrt(Math.pow(alpha, 2) * Math.pow(1 - x, 2) + Math.pow(beta, 2))
                    - alpha * (1 - x)
                    - beta;
            return delay;
          }

          @Override
          public boolean isNaturalFunction() {
            return true;
          }
        });

    // Compute the travel duration (hours) for a given length (km) and speed (km/h).
    // Call HOURS (LENGTH, SPEED)
    Parser.registerFunction(
        "HOURS",
        new Function() {
          @Override
          public int getNumberOfArguments() {
            return 2;
          }

          @Override
          public double eval(List<Expression> args) {

            double length = args.get(0).evaluate();
            double speed = args.get(1).evaluate();
            return safeDivide(length, speed);
          }

          @Override
          public boolean isNaturalFunction() {
            return true;
          }
        });

    // Compute the travel duration (minutes) for a given length (km) and speed (km/h).
    // Call MINUTES (LENGTH, SPEED)
    Parser.registerFunction(
        "MINUTES",
        new Function() {
          @Override
          public int getNumberOfArguments() {
            return 2;
          }

          @Override
          public double eval(List<Expression> args) {

            double length = args.get(0).evaluate();
            double speed = args.get(1).evaluate();
            return safeDivide(length * 60, speed);
          }

          @Override
          public boolean isNaturalFunction() {
            return true;
          }
        });

    // Compute the travel duration (seconds) for a given length (km) and speed (km/h).
    // Call SECONDS (LENGTH, SPEED)
    Parser.registerFunction(
        "SECONDS",
        new Function() {
          @Override
          public int getNumberOfArguments() {
            return 2;
          }

          @Override
          public double eval(List<Expression> args) {

            double length = args.get(0).evaluate();
            double speed = args.get(1).evaluate();
            return safeDivide(length * 3600, speed);
          }

          @Override
          public boolean isNaturalFunction() {
            return true;
          }
        });
  }

  /**
   * Returns the cost computed for a given virtual link.
   *
   * @param vl A virtual link.
   * @param computeDuration If true, compute transit time, else compute cost.
   * @return The computed cost. This function also can return Parse_ERROR if and error occurred
   *     during parsing or UNDEFINED_FUNCTION if no cost function was defined for this virtual link.
   */
  public double compute(VirtualLink vl, boolean computeDuration) {

    if (allowedMeans != null
        && (!isMeansAllowed(vl.getBeginVirtualNode()) || !isMeansAllowed(vl.getEndVirtualNode()))) {
      return UNDEFINED_FUNCTION;
    }

    int type = vl.getType();

    // Load the layer variable name (set to 1 for current layer)
    String layerVariableName;

    if (type == VirtualLink.TYPE_MOVE) {
      layerVariableName = linksEsriLayer[vl.getLayerIndex()].getLayerVariableName();
    } else {
      layerVariableName = nodesEsriLayer[vl.getLayerIndex()].getLayerVariableName();
    }

    if (!layerVariableName.equals(previousLayerVariableName)) {
      if (previousLayerVariableName != null) {
        setVariable(previousLayerVariableName, 0.0);
      }
      setVariable(layerVariableName, 1.0);
      previousLayerVariableName = layerVariableName;
    }

    char separator = '.';
    if (computeDuration) {
      separator = '@';
    }

    // Build cost function
    String costFunctionName = "";

    switch (type) {
      case VirtualLink.TYPE_LOAD:
        costFunctionName =
            "ld"
                + separator
                + vl.getEndVirtualNode().getMode()
                + ","
                + vl.getEndVirtualNode().getMeans();

        break;

      case VirtualLink.TYPE_UNLOAD:
        costFunctionName =
            "ul"
                + separator
                + vl.getBeginVirtualNode().getMode()
                + ","
                + vl.getBeginVirtualNode().getMeans();

        break;

      case VirtualLink.TYPE_MOVE:
        costFunctionName =
            "mv"
                + separator
                + vl.getBeginVirtualNode().getMode()
                + ","
                + vl.getBeginVirtualNode().getMeans();

        break;

      case VirtualLink.TYPE_TRANSHIP:
        costFunctionName =
            "tp"
                + separator
                + vl.getBeginVirtualNode().getMode()
                + ","
                + vl.getBeginVirtualNode().getMeans()
                + '-'
                + vl.getEndVirtualNode().getMode()
                + ","
                + vl.getEndVirtualNode().getMeans();

        break;

      case VirtualLink.TYPE_SWITCH:
        costFunctionName =
            "sw"
                + separator
                + vl.getBeginVirtualNode().getMode()
                + ","
                + vl.getBeginVirtualNode().getMeans()
                + '-'
                + vl.getEndVirtualNode().getMode()
                + ","
                + vl.getEndVirtualNode().getMeans();
        break;

      case VirtualLink.TYPE_TRANSIT:
        costFunctionName =
            "tr"
                + separator
                + vl.getBeginVirtualNode().getMode()
                + ","
                + vl.getBeginVirtualNode().getMeans();

        break;

      case VirtualLink.TYPE_STOP:
        costFunctionName =
            "stp"
                + separator
                + vl.getBeginVirtualNode().getMode()
                + ","
                + vl.getBeginVirtualNode().getMeans();

        break;
      default:
        break;
    }

    String defaultFormula;

    // At least the generic function must exists
    // Test the existence of time specific cost function
    if (timeSlice != -1) {
      String s = "t" + timeSlice + "." + new String(costFunctionName);
      defaultFormula = (String) costFunctions.get(s);
      if (defaultFormula == null) {
        defaultFormula = (String) costFunctions.get(costFunctionName);
      }
    } else {
      defaultFormula = (String) costFunctions.get(costFunctionName);
    }

    if (defaultFormula == null) {
      return UNDEFINED_FUNCTION;
    }

    // Set shp/dbf related variables in parser

    // Try to minimize the number of variables to update in the parser
    final boolean reloadVariables =
        currentType != type
            || currentLayer != vl.getLayerIndex()
            || currentRow != vl.getIndexInLayer();

    // Up or Downstream ?
    setVariable(NodusC.VARNAME_UPSTREAM, vl.getUpStream());

    currentType = type;
    currentLayer = vl.getLayerIndex();
    currentRow = vl.getIndexInLayer();
    if (vl.getBeginVirtualNode().getService() != vl.getEndVirtualNode().getService()) {
      setVariable(
          NodusC.VARNAME_FREQUENCY,
          project.getServiceHandler().frequencyByService(vl.getEndVirtualNode().getService()));
    } else {
      setVariable(NodusC.VARNAME_FREQUENCY, 0);
    }

    List<Object> values = null;
    if (reloadVariables) {
      int layerIndex = vl.getLayerIndex();
      Vector<?> fieldName = null;
      int indexInLayer = vl.getIndexInLayer();
      if (type == VirtualLink.TYPE_MOVE) {
        fieldName = linkFieldName[layerIndex];
        values = linksDbf[layerIndex].getRecord(indexInLayer);

        // Get RealLink object
        OMGraphic omg = links[layerIndex].getOMGraphicAt(indexInLayer);
        RealLink rl = (RealLink) omg.getAttribute(0);

        // Get length
        setVariable(NodusC.VARNAME_LENGTH, rl.getLength());

        // Remove the tranship variable if exists
        if (!hasMoveVariables) {
          scope.remove(NodusC.VARNAME_TRANSHIP);
        }

        hasMoveVariables = true;
      } else {
        fieldName = nodeFieldName[layerIndex];
        values = nodesDbf[layerIndex].getRecord(indexInLayer);

        // Get Tranship field
        setVariable(NodusC.VARNAME_TRANSHIP, (double) values.get(NodusC.DBF_IDX_TRANSHIP));

        // No VOLUME or LENGTH variable for nodes
        if (hasMoveVariables) {
          scope.remove(NodusC.VARNAME_VOLUME);
          scope.remove(NodusC.VARNAME_LENGTH);
          hasMoveVariables = false;
        }
      }

      // dbf fields
      for (int i = 0; i < fieldName.size(); i++) {
        String name = (String) fieldName.get(i);

        if (name != null) {
          double d = JDBCUtils.getDouble(values.get(i));
          setVariable(name, d);
        }
      }
    } // if reloadVariables

    // Traffic can change without changing the DBF record, including during a line search.
    // The same record also supplies both directions, whose PCU totals are independent.
    if (type == VirtualLink.TYPE_MOVE) {
      RealLink rl =
          (RealLink) links[vl.getLayerIndex()].getOMGraphicAt(vl.getIndexInLayer()).getAttribute(0);
      setVariable(NodusC.VARNAME_VOLUME, rl.getCurrentPassengerCarUnits(vl));
    }

    /* Cost functions can exist for a given scenario, group and class.
     * Test the different possibilities
     */
    String specificCostFunctionName = null;
    String costFunctionFormula = null;

    // A scenario, group and od class specific function?
    specificCostFunctionName = scenario + "." + costFunctionName + "." + groupNum + '-' + classNum;
    costFunctionFormula = (String) costFunctions.get(specificCostFunctionName);

    // A scenario and od class specific function?
    if (costFunctionFormula == null) {
      specificCostFunctionName = scenario + "." + costFunctionName + '-' + classNum;
      costFunctionFormula = (String) costFunctions.get(specificCostFunctionName);
    }

    // A scenario and group specific function?
    if (costFunctionFormula == null) {
      specificCostFunctionName = scenario + "." + costFunctionName + "." + groupNum;
      costFunctionFormula = (String) costFunctions.get(specificCostFunctionName);
    }

    // A scenario specific function?
    if (costFunctionFormula == null) {
      specificCostFunctionName = scenario + "." + costFunctionName;
      costFunctionFormula = (String) costFunctions.get(specificCostFunctionName);
    }

    // A group and od class specific function?
    if (costFunctionFormula == null) {
      specificCostFunctionName = costFunctionName + "." + groupNum + '-' + classNum;
      costFunctionFormula = (String) costFunctions.get(specificCostFunctionName);
    }

    // A od class specific function?
    if (costFunctionFormula == null) {
      specificCostFunctionName = costFunctionName + '-' + classNum;
      costFunctionFormula = (String) costFunctions.get(specificCostFunctionName);
    }

    // A group specific function?
    if (costFunctionFormula == null) {
      specificCostFunctionName = costFunctionName + "." + groupNum;
      costFunctionFormula = (String) costFunctions.get(specificCostFunctionName);
    }

    // No specific formula was found
    if (costFunctionFormula == null) {
      costFunctionFormula = defaultFormula;
    }

    if (costFunctionFormula.compareTo("null") == 0) {
      return UNDEFINED_FUNCTION;
    }

    // Parse each formula on first use, then refresh its bindings and evaluate it.
    if (scopedValueOfTime != null) {
      updateValueOfTime(
          type == VirtualLink.TYPE_LOAD ? vl.getEndVirtualNode() : vl.getBeginVirtualNode());
    }
    double value;
    try {
      value = expressionCache.evaluate(costFunctionFormula, scope);
    } catch (ParseException e) {
      errorMessage = vl.toString() + ": " + costFunctionFormula + '\n' + e.toString();
      return PARSER_ERROR;
    }

    if (Double.isNaN(value)) {
      errorMessage = vl.toString() + ": " + costFunctionFormula + " =  NaN\n";
      return PARSER_ERROR;
    }

    if (Double.isInfinite(value)) {
      errorMessage = vl.toString() + ": " + costFunctionFormula + " =  Infinity\n";
      return PARSER_ERROR;
    }

    // The cost must be positive
    if (value < 0) {
      errorMessage =
          costFunctionFormula
              + '\n'
              + i18n.get(CostParser.class, "Result_is_negative", "Result is negative");
      return PARSER_ERROR;
    }

    // A correct cost or duration was computed
    return value;
  }

  /**
   * Returns the error message, or null if no error.
   *
   * @return Error message
   */
  public String getErrorMessage() {
    return errorMessage;
  }

  /** Validates ALLOWED_MEANS declarations and selects the most specific list for each link type. */
  private boolean initialiseAllowedMeans() {
    for (String key : costFunctions.stringPropertyNames()) {
      if (!isAllowedMeansProperty(key)) {
        continue;
      }

      Matcher match = ALLOWED_MEANS_KEY.matcher(key);
      if (!match.matches()) {
        errorMessage = "Invalid ALLOWED_MEANS property: " + key;
        return false;
      }

      int mode = Integer.parseInt(match.group(2));
      int realMeans = Integer.parseInt(match.group(3));
      String value = costFunctions.getProperty(key);
      BitSet list = new BitSet(realMeans + 1);
      for (String token : value.split(",", -1)) {
        int means;
        try {
          means = Integer.parseInt(token.trim());
        } catch (NumberFormatException e) {
          means = 0;
        }
        if (means < 1 || means > realMeans) {
          errorMessage = key + " = " + value + ". Allowed means must be integers between 1 and "
              + realMeans + ".";
          return false;
        }
        list.set(means);
      }

      if (value.equals(getMostSpecificValue(match.group(1)))) {
        if (allowedMeans == null) {
          allowedMeans = new BitSet[NodusC.MAXMM][];
        }
        if (allowedMeans[mode] == null) {
          allowedMeans[mode] = new BitSet[NodusC.MAXMM];
        }
        allowedMeans[mode][realMeans] = list;
      }
    }
    return true;
  }

  private static boolean isAllowedMeansProperty(String key) {
    return key.equals(ALLOWED_MEANS) || key.startsWith(ALLOWED_MEANS + ".")
        || key.endsWith("." + ALLOWED_MEANS) || key.contains("." + ALLOWED_MEANS + ".");
  }

  /** Applies a real link's restriction to its movement and associated node operations. */
  private boolean isMeansAllowed(VirtualNode node) {
    // Loading/unloading terminal nodes have no associated real link.
    if (node.getRealLinkId() == 0) {
      return true;
    }
    BitSet[] restrictions = allowedMeans[node.getMode()];
    if (restrictions == null) {
      return true;
    }
    BitSet allowed = restrictions[node.getRealLinkMeans()];
    return allowed == null || allowed.get(node.getMeans());
  }

  /** Loads only the scoped rates selected for this parser's commodity, scenario and OD class. */
  private boolean initialiseValueOfTime() {
    Set<String> seen = new HashSet<>();
    for (String propertyName : costFunctions.stringPropertyNames()) {
      if (!propertyName.contains(VOT_PREFIX)) {
        continue;
      }
      Matcher match = SCOPED_VOT.matcher(propertyName);
      if (!match.matches() || Integer.parseInt(match.group(4)) != groupNum
          || !seen.add(match.group(1))) {
        continue;
      }
      String core = VOT_PREFIX + match.group(1) + "." + groupNum;
      String key = scopedVotKey(costFunctions, scenario, classNum, core);
      if (key != null) {
        String text = costFunctions.getProperty(key);
        double value;
        try {
          value = Double.parseDouble(text);
        } catch (NumberFormatException e) {
          value = Double.NaN;
        }
        if (!Double.isFinite(value) || value < 0) {
          errorMessage = key + " = " + text + ". VOT must be a finite, nonnegative number.";
          return false;
        }
        if (scopedValueOfTime == null) {
          scopedValueOfTime = new Double[NodusC.MAXMM][];
          Variable generic = scope.find(NodusC.VARNAME_VOT);
          genericValueOfTime = generic == null ? null : generic.getValue();
        }
        int mode = Integer.parseInt(match.group(2));
        int means = match.group(3) == null ? NodusC.MAXMM : Integer.parseInt(match.group(3));
        if (scopedValueOfTime[mode] == null) {
          scopedValueOfTime[mode] = new Double[NodusC.MAXMM + 1];
        }
        scopedValueOfTime[mode][means] = value;
      }
    }
    return true;
  }

  private static String scopedVotKey(Properties rates, int scenario, int odClass, String core) {
    String classKey = core + "-" + odClass;
    String scenarioKey = scenario + "." + core;
    String scenarioClassKey = scenario + "." + classKey;
    if (odClass >= 0 && rates.getProperty(scenarioClassKey) != null) {
      return scenarioClassKey;
    }
    if (rates.getProperty(scenarioKey) != null) {
      return scenarioKey;
    }
    if (odClass >= 0 && rates.getProperty(classKey) != null) {
      return classKey;
    }
    return rates.getProperty(core) == null ? null : core;
  }

  private void updateValueOfTime(VirtualNode vehicle) {
    Double value = null;
    int mode = vehicle.getMode();
    int means = vehicle.getMeans();
    if (mode >= 0 && mode < NodusC.MAXMM && scopedValueOfTime[mode] != null) {
      Double[] rates = scopedValueOfTime[mode];
      if (means >= 0 && means < NodusC.MAXMM) {
        value = rates[means];
      }
      if (value == null) {
        value = rates[NodusC.MAXMM];
      }
    }
    if (value == null) {
      value = genericValueOfTime;
    }
    if (value == null) {
      scope.remove(NodusC.VARNAME_VOT);
    } else {
      setVariable(NodusC.VARNAME_VOT, value);
    }
  }

  /**
   * Looks for a specific scenario, group and/or class value of a variable.
   *
   * @return The "most specific" vaule for a variable.
   */
  private String getMostSpecificValue(String varName) {
    return getMostSpecificValue(costFunctions, varName, scenario, groupNum, classNum);
  }

  private static String getMostSpecificValue(Properties costFunctions, String varName,
      int scenario, int groupNum, int classNum) {
    String propName;
    String propValue = null;

    // Is there a scenario, group and od class specific variable?
    if (classNum != -1) {
      propName = scenario + "." + varName + "." + groupNum + "-" + classNum;
      propValue = costFunctions.getProperty(propName);
    }

    // Is there a scenario and od class specific variable?
    if (propValue == null && classNum != -1) {
      propName = scenario + "." + varName + "-" + classNum;
      propValue = costFunctions.getProperty(propName);
    }

    // Is there a scenario and group specific variable?
    if (propValue == null) {
      propName = scenario + "." + varName + "." + groupNum;
      propValue = costFunctions.getProperty(propName);
    }

    // Is there a scenario specific variable?
    if (propValue == null) {
      propName = scenario + "." + varName;
      propValue = costFunctions.getProperty(propName);
    }

    // Is there a group and od class specific variable?
    if (propValue == null && classNum != -1) {
      propName = varName + "." + groupNum + "-" + classNum;
      propValue = costFunctions.getProperty(propName);
    }

    // Is there od class specific variable?
    if (propValue == null && classNum != -1) {
      propName = varName + "-" + classNum;
      propValue = costFunctions.getProperty(propName);
    }

    // Is there a group specific variable?
    if (propValue == null) {
      propName = varName + "." + groupNum;
      propValue = costFunctions.getProperty(propName);
    }

    // Get the generic value of the variable
    if (propValue == null) {
      propName = varName;
      propValue = costFunctions.getProperty(propName);
    }

    return propValue;
  }

  /**
   * Returns the variable name of a property without its group, class or scenario attributes.
   *
   * @param propertyName The name stored in the costs file.
   * @return The variable name without its attributes or null if something was wrong.
   */
  private String getVarName(String propertyName) {

    // Split into tokens that can be separated by "-" or "." delimiters
    String[] tokens = propertyName.split("[-.]");

    // The token that doesn't represent an integer (scenario, class or group) is the variable name
    for (int i = 0; i < tokens.length; i++) {
      try {
        Integer.parseInt(tokens[i]);
      } catch (NumberFormatException e) {
        return tokens[i];
      }
    }

    // The costs functions file may contain other entries that are not recognized as valid
    // variables.
    return null;
  }

  /**
   * Reads the cost function files to initialize all the variables. Returns false on error.
   *
   * @return boolean True on success
   */
  private boolean initialiseVariables() {

    HashMap<String, String> hm = new HashMap<String, String>();

    Enumeration<?> enumerator = costFunctions.propertyNames();

    // Browse through the costs and identify all the variables
    for (; enumerator.hasMoreElements(); ) {
      // Get property name
      String propName = (String) enumerator.nextElement();

      // Non-numeric variables and ALLOWED_MEANS lists are handled separately.
      if (propName.startsWith("@") || isAllowedMeansProperty(propName)) {
        continue;
      }

      // Cost functions are not parsed now
      if (isCostFunction(propName)) {
        continue;
      }

      // Get the name of the variable without attributes
      String varName = getVarName(propName);

      // Is this variable already set ?
      if (hm.get(varName) != null) {
        continue;
      }

      // Get specific value for this variable, if any
      String value = getMostSpecificValue(varName);

      // Store this variable if valid
      if (value != null) {
        hm.put(varName, value);
      }
    }

    // At this point, all the variables are identified, but their value may reference another
    // variable. Try to parse all the variables to valid double values.
    boolean foundAValidValue = true;
    Expression expression;
    while (foundAValidValue) {

      // Any variable to parse ?
      if (hm.isEmpty()) {
        break;
      }

      foundAValidValue = false;

      Iterator<Entry<String, String>> it = hm.entrySet().iterator();
      while (it.hasNext()) {
        Map.Entry<String, String> pair = (Map.Entry<String, String>) it.next();

        // Try to parse the value
        try {
          expression = Parser.parse(pair.getValue(), scope);
        } catch (ParseException e) {
          // This value probably makes reference to another variable

          continue;
        }

        // Store the variable if it could be parsed
        setVariable((String) pair.getKey(), expression.evaluate());

        // Remove this variable from the hashmap as it is resolved
        it.remove();

        // A next iteration may be needed
        foundAValidValue = true;
      }
    }

    // If at least one variable could not be parsed...
    if (!hm.isEmpty()) {
      Iterator<Entry<String, String>> it = hm.entrySet().iterator();
      Map.Entry<String, String> pair = (Map.Entry<String, String>) it.next();

      errorMessage =
          MessageFormat.format(
              i18n.get(CostParser.class, "is_not_a_valid_number", "\"{0}\" cannot be parsed"),
              pair.getKey() + " = " + pair.getValue());
      return false;
    }

    return true;
  }

  /**
   * Tests if a property name is a cost or transit time function.
   *
   * @param propertyName Property name.
   * @return True if the property name is a cost function.
   */
  private boolean isCostFunction(String propertyName) {
    // Costs
    if (propertyName.startsWith("ld.")
        || propertyName.startsWith("ul.")
        || propertyName.startsWith("tr.")
        || propertyName.startsWith("tp.")
        || propertyName.startsWith("mv.")
        || propertyName.startsWith("sw.")
        || propertyName.startsWith("stp.")) {
      return true;
    }

    return isDurationFunction(propertyName);
  }

  private static boolean isDurationFunction(String key) {
    return key.startsWith("ld@")
        || key.startsWith("ul@")
        || key.startsWith("tr@")
        || key.startsWith("tp@")
        || key.startsWith("mv@")
        || key.startsWith("sw@")
        || key.startsWith("stp@");
  }

  /**
   * Tests whether the cost properties define any transit-time functions.
   *
   * @param costs cost file properties
   * @return true if a duration function is defined
   */
  public static boolean hasDurationFunctions(Properties costs) {
    return costs.stringPropertyNames().stream()
        .anyMatch(key -> isDurationFunction(key) || isScenarioDurationFunction(key));
  }

  private static boolean isScenarioDurationFunction(String key) {
    int separator = key.indexOf('.');
    return separator > 0 && key.substring(0, separator).matches("-?[0-9]+")
        && isDurationFunction(key.substring(separator + 1));
  }

  /**
   * Tests if the parser is initialized.
   *
   * @return True if the parser is initialized.
   */
  public boolean isInitialized() {
    return initialized;
  }

  /** Create or update a variable in the parser. */
  private void setVariable(String name, boolean upStream) {
    double value = 0;
    if (upStream) {
      value = 1;
    }
    scope.create(name).setValue(value);
  }

  /** Create or update a variable in the parser. */
  private void setVariable(String name, double value) {
    scope.create(name).setValue(value);
  }
}
