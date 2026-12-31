# Start Python and R bridges for one project

This guide covers bridge setup and client connections. For running Groovy scripts,
general lifecycle hooks and example limitations, see the [scripting guide](README.md).

Nodus bundles the Java server libraries `lib/py4j-0.10.9.9.jar` and
`lib/j4r-1.3.0.jar`, plus the R client archive **1.3.0**. Install the matching
client in your Python or R environment as described below. The server libraries provide access to the
Nodus Java API from the client processes.

## Enable a bridge in the demo or another project

Open the installed `demo/demo.groovy` ([source](https://github.com/jourquin/Nodus/blob/master/demo/demo.groovy)) and set `enablePython` or `enableR` to
`true`. Both switches default to `false`. You can enable either bridge or both.
Select the **Demo** pack in the installer to include this hook.

For another project, copy the example beside the `.nodus` file and rename it to match
the project basename, including capitalization. For example, `MyProject.nodus`
uses `MyProject.groovy`. If the project already has a hook, merge the relevant
bridge code into it.

Reopen the project after editing the script. Choose **Trust and register** at the
project code prompt if you trust its contents. Nodus asks again after the script
changes. **Open without scripts and plugins** skips the hook, so the bridges stay
off. Nodus automatically approves the unchanged demo from the installer, with both bridges
off. Enabling either switch changes the shipped script and restores the normal trust prompt.

Nodus supplies `openProject=true` to the opening hook and `closeProject=true` to
the normal closing hook. It supplies `nodusMapPanel` as the API entry point. The
example starts the bridges in the opening hook. It registers their shutdown
actions with `registerProjectCleanup`, which Nodus runs on normal project close,
failed opening, or database connection loss. Existing hooks that kept their server
instances with `storeObject` can use this cleanup mechanism for automatic shutdown.

## Addresses, ports, and credentials

| Bridge | Listening address | Ports | Credential property |
| --- | --- | --- | --- |
| Python (Py4J) | `127.0.0.1` | `25333` | `bridge.py4j.token` |
| R (J4R) | `127.0.0.1` | Client `18000` and `18001`, internal `50010` and `50011` | `bridge.j4r.key` |

Both clients must run on the same computer as Nodus. The R client's `public=TRUE`
option selects the existing server started by Nodus. The bundled J4R build uses
loopback for both its client and internal sockets. If an instance already uses
the example ports, choose different ports in the hook and matching client.
Start each bridge from one project or application hook to avoid port conflicts.

Nodus generates and reuses the token and key at startup. They are stored in the
current user's `~/.nodus9.properties` (`%USERPROFILE%\.nodus9.properties` on
Windows). Keep that file private. Nodus restricts its
permissions to the owner where POSIX permissions are supported. A separate empty
`.nodus9.properties.lock` file coordinates updates between instances. To rotate the
credentials, close all Nodus instances, remove the two credential properties, and
restart Nodus before reconnecting the clients.

If an enabled bridge fails to start, check whether its ports are already in use
and whether Nodus could save the bridge credentials at startup. Select the
**Scripts** pack in the installer to include the example clients and the J4R R
package archive.

For direct database access, see the
[database connection guide](../ADVANCED.md#local-database-servers-and-external-jdbc-connections).

## Connect clients

Wait for the project to finish opening before connecting a client.
Review the [example limitations](README.md#basic-examples-and-current-limitations)
before running the examples, particularly the R record-indexing limitation.

### Python client

Install the client matching the bundled Py4J server version:

```sh
python3 -m pip install py4j==0.10.9.9
```

With Nodus, its project and the bridge running, execute this from the repository root:

```sh
python3 scripts/example.py
```

The [Python example](example.py) reads `bridge.py4j.token` from
`~/.nodus9.properties`, connects to `127.0.0.1:25333` and obtains `nodusMapPanel`
from `gateway.entry_point`. A custom server port also requires a matching client
configuration.

### R client

Install the included [J4R client archive](J4R_1.3.0.tar.gz) from an R session
whose working directory is the repository root:

```r
install.packages("scripts/J4R_1.3.0.tar.gz", repos = NULL, type = "source")
```

With Nodus, its project and the bridge running, execute:

```r
source("scripts/example.R")
```

The [R example](example.R) reads `bridge.j4r.key` from the Nodus preferences file,
connects to `127.0.0.1` with `connectToJava(...)` using client ports `18000:18001`, internal
ports `50010:50011` and `public=TRUE`, then retrieves `nodusMapPanel` with
`getMainInstance()`. It calls `shutdownClient()` when it finishes; Nodus controls
the registered server lifetime, so disconnecting the client does not close the project.
