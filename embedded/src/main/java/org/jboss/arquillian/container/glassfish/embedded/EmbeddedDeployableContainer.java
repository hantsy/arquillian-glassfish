/*
 * JBoss, Home of Professional Open Source
 * Copyright 2010, Red Hat Middleware LLC, and individual contributors
 * by the @authors tag. See the copyright.txt in the distribution for a
 * full listing of individual contributors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * http://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.jboss.arquillian.container.glassfish.embedded;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.ServletRegistration;

import org.glassfish.embeddable.CommandResult;
import org.glassfish.embeddable.CommandRunner;
import org.glassfish.embeddable.GlassFish;
import org.glassfish.embeddable.GlassFishException;
import org.glassfish.embeddable.GlassFishProperties;
import org.glassfish.embeddable.GlassFishRuntime;
import org.glassfish.embeddable.web.Context;
import org.glassfish.embeddable.web.VirtualServer;
import org.glassfish.embeddable.web.WebContainer;
import org.jboss.arquillian.container.spi.client.container.DeployableContainer;
import org.jboss.arquillian.container.spi.client.container.DeploymentException;
import org.jboss.arquillian.container.spi.client.container.LifecycleException;
import org.jboss.arquillian.container.spi.client.protocol.ProtocolDescription;
import org.jboss.arquillian.container.spi.client.protocol.metadata.HTTPContext;
import org.jboss.arquillian.container.spi.client.protocol.metadata.ProtocolMetaData;
import org.jboss.arquillian.container.spi.client.protocol.metadata.Servlet;
import org.jboss.shrinkwrap.api.Archive;
import org.jboss.shrinkwrap.api.ArchivePath;
import org.jboss.shrinkwrap.api.exporter.ZipExporter;
import org.jboss.shrinkwrap.api.spec.EnterpriseArchive;
import org.jboss.shrinkwrap.api.spec.WebArchive;
import org.jboss.shrinkwrap.descriptor.api.Descriptor;

/**
 * Runs GlassFish Embedded in the test JVM, from the test class path, bootstrapped
 * directly through the official GlassFish embedded API
 * ({@link GlassFishRuntime#bootstrap()}, {@link GlassFishRuntime#newGlassFish(GlassFishProperties)}):
 * it boots at {@link #start}, and {@link #stop} stops it and shuts the runtime down,
 * so that it can start again in the same JVM.
 *
 * @see org.jboss.arquillian.container.glassfish.managed.ManagedDeployableContainer
 */
public class EmbeddedDeployableContainer implements DeployableContainer<EmbeddedContainerConfiguration> {

    private static final Logger log = Logger.getLogger(EmbeddedDeployableContainer.class.getName());

    private static final String SYSTEM_PROPERTY_REGEX = "\\$\\{(.*)\\}";
    private static final String COMMAND_ADD_RESOURCES = "add-resources";

    // TODO: open configuration up for bind address
    private static final String ADDRESS = "localhost";

    private EmbeddedContainerConfiguration configuration;
    private GlassFishRuntime runtime;
    private GlassFish glassfish;

    private boolean cleanup;
    private boolean cleanupRegistered;
    private int bindHttpPort;
    private int bindHttpsPort;

    @Override
    public Class<EmbeddedContainerConfiguration> getConfigurationClass() {
        return EmbeddedContainerConfiguration.class;
    }

    @Override
    public ProtocolDescription getDefaultProtocol() {
        return new ProtocolDescription("Servlet 5.0");
    }

    @Override
    public void setup(EmbeddedContainerConfiguration configuration) {
        this.configuration = configuration;
        // An instance root that exists already is the user's, which stays.
        cleanup = configuration.isCleanup()
            && (configuration.getInstanceRoot() == null || !new File(configuration.getInstanceRoot()).exists());
    }

    /**
     * Boot GlassFish, on the configured ports: without an instance root or a
     * {@code domain.xml} of the user's own, on {@code bindHttpPort} and
     * {@code bindHttpsPort}, and with one, on those of the two that are set,
     * and else on its own.
     */
    @Override
    public void start() throws LifecycleException {
        boolean ownConfig = configuration.getInstanceRoot() != null || configuration.getConfigurationXml() != null;

        // Point the embedded runtime at the GlassFish installation, if configured.
        if (configuration.getInstallRoot() != null) {
            System.setProperty("com.sun.aas.installRoot", configuration.getInstallRoot());
        }

        try {
            var bootstrap = GlassFishRuntime.bootstrap();
            var props = new GlassFishProperties();

            boolean setsHttpPort = !ownConfig || configuration.getBindHttpPort() != 0;
            if (setsHttpPort) {
                bindHttpPort = configuration.getBindHttpPort();
                props.setPort("http-listener", bindHttpPort);
            }
            if (!ownConfig || configuration.getBindHttpsPort() != 0) {
                bindHttpsPort = configuration.getBindHttpsPort();
                props.setPort("https-listener", bindHttpsPort);
            }

            runtime = bootstrap;
            glassfish = runtime.newGlassFish(props);
            glassfish.start();
            registerCleanup();
            if (!setsHttpPort) {
                readBindingHttpPort();
            }
            bindCommandRunner();
        } catch (Exception e) {
            if (glassfish != null) {
                try {
                    glassfish.stop();
                } catch (Exception stopEx) {
                    log.log(Level.WARNING, "Failed to stop GlassFish after start failure", stopEx);
                }
                glassfish = null;
            }
            if (runtime != null) {
                try {
                    runtime.shutdown();
                } catch (Exception stopEx) {
                    log.log(Level.WARNING, "Failed to shutdown GlassFish runtime after start failure", stopEx);
                }
                runtime = null;
            }
            throw new LifecycleException("Could not start GlassFish Embedded", e);
        }

        // Server needs to be started before we can deploy resources
        for (String resource : configuration.getResourcesXmlList()) {
            try {
                executeCommand(COMMAND_ADD_RESOURCES, resource);
            } catch (Throwable e) {
                throw new RuntimeException("Could not deploy resources file: " + resource, e);
            }
        }
    }

    @Override
    public void stop() throws LifecycleException {
        if (glassfish == null) {
            return;
        }

        try {
            unbindCommandRunner();
        } catch (Exception e) {
            throw new LifecycleException("Could not stop GlassFish Embedded", e);
        } finally {
            try {
                glassfish.stop();
            } catch (Exception e) {
                log.log(Level.WARNING, "Failed to stop GlassFish", e);
            } finally {
                try {
                    runtime.shutdown();
                } catch (Exception e) {
                    log.log(Level.WARNING, "Failed to shutdown GlassFish runtime", e);
                }
                glassfish = null;
                runtime = null;
            }
        }

        // Clean up instance root if configured
        if (instanceRootToCleanup != null) {
            File root = new File(instanceRootToCleanup);
            if (root.isDirectory()) {
                deleteRecursive(root);
            }
            instanceRootToCleanup = null;
        }
    }

    private String instanceRootToCleanup;

    /**
     * Records the instance root for cleanup on {@link #stop()}.
     */
    private void registerCleanup() {
        String instanceRoot = System.getProperty("com.sun.aas.instanceRoot");
        if (!cleanup || instanceRoot == null) {
            return;
        }

        instanceRootToCleanup = instanceRoot;
    }

    @Override
    public ProtocolMetaData deploy(Archive<?> archive) throws DeploymentException {
        String deploymentName = createDeploymentName(archive.getName());
        try {
            glassfish.getDeployer().deploy(toUri(archive), "--name", deploymentName);
        } catch (Exception e) {
            throw new DeploymentException("Could not deploy " + archive.getName(), e);
        }

        try {
            var httpContext = new HTTPContext(ADDRESS, bindHttpPort);

            findServlets(httpContext, resolveWebArchiveNames(archive));

            return new ProtocolMetaData()
                .addContext(httpContext);
        } catch (GlassFishException e) {
            throw new DeploymentException("Could not probe GlassFish embedded for environment", e);
        }
    }

    /**
     * @param archive the deployed archive
     * @return the deployment names of the web archives contained in the archive
     */
    private String[] resolveWebArchiveNames(Archive<?> archive) {
        if (archive instanceof WebArchive) {
            return new String[] {createDeploymentName(archive.getName())};
        } else if (archive instanceof EnterpriseArchive) {
            var deploymentNames = new ArrayList<String>();
            for (ArchivePath path : archive.getContent(org.jboss.shrinkwrap.api.Filters.include(".*\\.war")).keySet()) {
                deploymentNames.add(createDeploymentName(path.get()));
            }

            return deploymentNames.toArray(new String[0]);
        }

        return new String[0];
    }

    @Override
    public void undeploy(Archive<?> archive) throws DeploymentException {
        try {
            glassfish.getDeployer().undeploy(createDeploymentName(archive.getName()));
        } catch (Exception e) {
            throw new DeploymentException("Could not undeploy " + archive.getName(), e);
        }
    }

    @Override
    public void deploy(Descriptor descriptor) throws DeploymentException {
        throw new UnsupportedOperationException("Not implemented");
    }

    @Override
    public void undeploy(Descriptor descriptor) throws DeploymentException {
        throw new UnsupportedOperationException("Not implemented");
    }

    private String createDeploymentName(String archiveName) {
        String correctedName = archiveName;
        if (correctedName.startsWith("/")) {
            correctedName = correctedName.substring(1);
        }
        if (correctedName.indexOf(".") != -1) {
            correctedName = correctedName.substring(0, correctedName.lastIndexOf("."));
        }
        return correctedName;
    }

    /**
     * Exports the ShrinkWrap {@link Archive} to a temporary file using NIO and
     * returns its {@link URI} for the embedded GlassFish deployer.
     */
    private URI toUri(Archive<?> archive) throws IOException {
        var temp = Files.createTempFile("arquillian-deploy-", archive.getName());
        temp.toFile().deleteOnExit();
        try (var in = archive.as(ZipExporter.class).exportAsInputStream()) {
            Files.copy(in, temp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        return temp.toUri();
    }

    public void findServlets(HTTPContext httpContext, String[] webArchiveNames) throws GlassFishException {
        var webContainer = glassfish.getService(WebContainer.class);
        for (String deploymentName : webArchiveNames) {
            for (var server : webContainer.getVirtualServers()) {
                com.sun.enterprise.web.WebModule webModule = null;

                for (Context serverContext : server.getContexts()) {
                    if (serverContext instanceof com.sun.enterprise.web.WebModule wm
                        && wm.getID().startsWith(deploymentName)) {
                        webModule = wm;
                    }
                }

                if (webModule == null && server instanceof com.sun.enterprise.web.VirtualServer vs) {
                    var child = vs.findChild("/" + deploymentName);
                    if (child instanceof com.sun.enterprise.web.WebModule wm2) {
                        webModule = wm2;
                    }
                }

                if (webModule != null) {
                    for (var entry : webModule.getServletRegistrations().entrySet()) {
                        httpContext.add(new Servlet(entry.getKey(), webModule.getContextPath()));
                    }
                }
            }
        }
    }

    private String executeCommand(String command, String... parameterList) throws Throwable {
        var runner = glassfish.getCommandRunner();
        var result = runner.run(command, parameterList);

        switch (result.getExitStatus()) {
            case FAILURE, WARNING -> {
                var cause = result.getFailureCause();
                throw (cause != null) ? cause : new GlassFishException(command + " " + String.join(" ", parameterList)
                    + ": " + result.getOutput());
            }
            case SUCCESS -> log.log(Level.INFO, "command {0} parameters{1} result: {2}",
                new Object[]{command, parameterList, result.getOutput()});
        }
        return result.getOutput();
    }

    private void bindCommandRunner() throws Exception {
        new javax.naming.InitialContext().bind("org.glassfish.embeddable.CommandRunner", glassfish.getCommandRunner());
    }

    private void unbindCommandRunner() throws Exception {
        new javax.naming.InitialContext().unbind("org.glassfish.embeddable.CommandRunner");
    }

    private void deleteRecursive(File dir) {
        if (dir == null) {
            throw new IllegalArgumentException("directory cannot be null");
        }

        if (!dir.isDirectory()) {
            throw new IllegalArgumentException("directory must be a directory");
        }

        if (dir.exists()) {
            for (File file : dir.listFiles()) {
                if (file.isDirectory()) {
                    deleteRecursive(file);
                    file.delete();
                } else {
                    file.delete();
                }
            }
            dir.delete();
        }
    }

    /**
     * Populates the bindHttpPort value by reading the GlassFish configuration.
     *
     * @throws LifecycleException when there is failure reading the configuration
     */
    private void readBindingHttpPort() throws LifecycleException {
        var config = fetchAttribute("servers.server.server.config-ref");

        var virtualServers = fetchAttributes("configs.config." + config + ".http-service.virtual-server.*.id");
        for (var virtualServer : virtualServers) {
            if ("__asadmin".equals(virtualServer)) {
                continue;
            }
            var networkListenerList = fetchAttribute("configs.config." + config + ".http-service.virtual-server."
                + virtualServer + ".network-listeners");

            for (var networkListener : networkListenerList.split(",")) {
                var listenPort = readNetworkListenerPort(config, networkListener.trim());
                if (listenPort != null) {
                    bindHttpPort = listenPort;
                }
            }
        }
    }

    private Integer readNetworkListenerPort(String config, String networkListener) throws LifecycleException {
        var enabled = Boolean.parseBoolean(fetchAttribute("configs.config." + config
            + ".network-config.network-listeners.network-listener." + networkListener + ".enabled"));

        if (!enabled) {
            return null;
        }

        var protocol = fetchAttribute("configs.config." + config
            + ".network-config.network-listeners.network-listener." + networkListener + ".protocol");
        var securityEnabled = Boolean.parseBoolean(fetchAttribute("configs.config." + config
            + ".network-config.protocols.protocol." + protocol + ".security-enabled"));

        if (securityEnabled) {
            return null;
        }

        var portNum = fetchAttribute("configs.config." + config
            + ".network-config.network-listeners.network-listener." + networkListener + ".port");
        var matcher = Pattern.compile(SYSTEM_PROPERTY_REGEX).matcher(portNum);
        if (matcher.matches()) {
            var propertyName = matcher.group(1);
            portNum = fetchAttribute("configs.config." + config + ".system-property." + propertyName + ".value");
            return Integer.parseInt(portNum);
        }
        return Integer.parseInt(portNum);
    }

    private List<String> fetchAttributes(String... parameterList) throws LifecycleException {
        try {
            var result = new ArrayList<String>();

            var lines = executeCommand("get", parameterList).split("\\n");

            for (var ctr = 1; ctr < lines.length; ctr++) {
                result.add(lines[ctr].split("=")[1]);
            }

            return result;
        } catch (Throwable ex) {
            throw new LifecycleException("Failed to read the HTTP listener configuration.", ex);
        }
    }

    private String fetchAttribute(String... parameterList) throws LifecycleException {
        try {
            return executeCommand("get", parameterList)
                .split("\\n")[1]
                .split("=")[1];
        } catch (Throwable ex) {
            throw new LifecycleException("Failed to read the HTTP listener configuration.", ex);
        }
    }
}
