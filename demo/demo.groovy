/*
 * Copyright (c) 1991-2027 Université catholique de Louvain,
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

import edu.uclouvain.core.nodus.NodusProject;
import java.net.InetAddress;
import java.util.Properties;
import j4r.net.server.JavaGatewayServer;
import j4r.net.server.ServerConfiguration;
import py4j.GatewayServer;

/*
 * Optional bridges for this project. After changing a switch, reopen the project and
 * approve the updated script. Client setup is described in scripts/Python_and_R_bridges.md.
 */
boolean enablePython = false;
boolean enableR = false;

// Nodus invokes registered shutdown actions on project close, failed opening, and connection loss.
if (!openProject || (!enablePython && !enableR)) {
    return;
}

NodusProject project = nodusMapPanel.getNodusProject();
Properties preferences = nodusMapPanel.getNodusProperties();

if (enablePython) {
    String token = preferences.getProperty("bridge.py4j.token");
    if (token == null || token.trim().isEmpty()) {
        throw new IllegalStateException("Missing bridge.py4j.token in .nodus9.properties");
    }
    GatewayServer pythonBridge = new GatewayServer.GatewayServerBuilder()
        .entryPoint(nodusMapPanel)
        .javaAddress(InetAddress.getByName("127.0.0.1"))
        .javaPort(25333)
        .authToken(token)
        .build();
    startProjectBridge(project, "Python bridge", pythonBridge::start, pythonBridge::shutdown);
}

if (enableR) {
    String key = preferences.getProperty("bridge.j4r.key");
    if (key == null || !key.isInteger() || key.toInteger() <= 0) {
        throw new IllegalStateException(
            "Set bridge.j4r.key to a positive integer in .nodus9.properties");
    }
    // The J4R build bundled with Nodus binds the client and internal sockets to loopback.
    ServerConfiguration config = new ServerConfiguration(
        1, 10, new int[] {18000, 18001}, new int[] {50010, 50011}, key.toInteger());
    JavaGatewayServer rBridge = new JavaGatewayServer(config, nodusMapPanel);
    startProjectBridge(project, "R bridge", rBridge::startApplication, rBridge::requestShutdown);
}

/** Starts a bridge and transfers ownership of its shutdown action to the project. */
void startProjectBridge(NodusProject project, String name, Runnable start, Runnable shutdown) {
    try {
        start.run();
        project.registerProjectCleanup(name, shutdown);
    } catch (Exception failure) {
        // Registration can fail if the project starts closing during startup.
        try {
            shutdown.run();
        } catch (Exception cleanup) {
            failure.addSuppressed(cleanup);
        }
        throw failure;
    }
}
