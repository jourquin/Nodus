/*
 * Copyright (c) 1991-2027 Université catholique de Louvain
 * This file is part of Nodus, distributed under the GNU GPL, version 3 or later.
 */

/**
 * Plugin discovery, project code verification and Groovy script execution.
 *
 * <p>{@link edu.uclouvain.core.nodus.extensions.PluginsLoader} discovers application plugins, and
 * {@link edu.uclouvain.core.nodus.extensions.ModalSplitMethodsLoader} loads modal-choice plugins
 * and coordinates upgrades for legacy JARs. {@link
 * edu.uclouvain.core.nodus.extensions.PluginClassPath} keeps class and resource lookup available
 * for the lifetime of the loaded plugins.
 *
 * <p>{@link edu.uclouvain.core.nodus.extensions.ProjectCode} inventories scripts, plugin JARs
 * and their local dependencies for project approval. It prepares verified copies of approved
 * archives and passes verified script bytes to {@link
 * edu.uclouvain.core.nodus.extensions.ScriptRunner}. {@link
 * edu.uclouvain.core.nodus.extensions.NodusGroovyShell} supplies the script naming and source
 * path conventions used by the runner and the interactive consoles.
 *
 * <p>Plugin authors implement {@link edu.uclouvain.core.nodus.NodusPlugin} or {@link
 * edu.uclouvain.core.nodus.compute.modalsplit.ModalSplitMethod}.
 */
package edu.uclouvain.core.nodus.extensions;
