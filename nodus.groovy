/*
 * Copyright (c) 1991-2026 Université catholique de Louvain, 
 * Center for Operations Research and Econometrics (CORE)
 * http://www.uclouvain.be
 * 
 * This file is part of Nodus.
 * 
 * Nodus is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see http://www.gnu.org/licenses/.
 */

import com.bbn.openmap.proj.coords.LatLonPoint;

/**
 * Sample "autoexec" Groovy script. The "nodus.groovy" script, if exists, is run by Nodus at
 * launch time and also just before exit.
 * 
 * Three variables are set by Nodus when this script is called:
 * - startNodus = true and quitNodus = false at startup
 * - startNodus = false and quiteNodus = true at closing
 * - nodusMapPanel, the NodusMapPanel instance of the running Nodus. This is used as entry point 
 *   to the API.
 * 
 * This example shows how to interact with the Nodus API (zoom on the European zone of the 
 * World map). 
 * 
 * The same "autoexec" mechanism exists at the projet level: if a [projetname].groovy script is
 * found in the directory that contains the [projetname].nodus file, it is executed when the 
 * project is loaded and closed. The "openProject", "closeProject" and "nodusMapPanel" variables
 * are then set by Nodus.
 *
 * Public mutable NodusC settings configured here at startup become the application defaults.
 * Nodus restores these defaults before loading each project, then runs its project script.
 * Overrides made by a project script do not carry over to the next project.
 */

if (startNodus) {
	/* 
	 * Present an European view to the user instead of the World map.
	 */
	nodusMapPanel.getMapBean().setScale((float) 1.4E7);
	nodusMapPanel.getMapBean().setCenter(new LatLonPoint.Double(50.0, 4.0));
	nodusMapPanel.getMapBean().validate();

	// Uncomment to require more wheel movement before each zoom step. The default is 1.0.
	// edu.uclouvain.core.nodus.NodusC.mapWheelZoomThreshold = 2.0
	
	// Set the assignment rutime audit
	edu.uclouvain.core.nodus.NodusC.displayComputingTimes = false
	if (edu.uclouvain.core.nodus.NodusC.displayComputingTimes) {
		System.out.println("Assignment runtime audit is enabled");
	}

	// Set false to hide informational assignment completion dialogs.
	// Errors and non-convergence warnings remain visible.
	edu.uclouvain.core.nodus.NodusC.displayAssignmentInformationDialogs = true

	// Set true to include workflow diagnostics and saved parameters in estimation reports.
	edu.uclouvain.core.nodus.NodusC.includeEstimationWorkflowDiagnostics = false
}
