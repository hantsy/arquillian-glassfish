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
import java.net.URI;
import java.util.Collections;
import java.util.List;

import org.jboss.arquillian.container.spi.ConfigurationException;
import org.jboss.arquillian.container.spi.client.container.ContainerConfiguration;

/**
 * Minimal configuration for the embedded GlassFish container. Only the
 * properties needed to bootstrap GlassFish in-process are exposed; everything
 * else uses sensible defaults.
 * <p>
 * Properties are read from system properties by default, matching the
 * behaviour of {@link org.jboss.arquillian.container.glassfish.managed.ManagedContainerConfiguration}.
 *
 * @see org.jboss.arquillian.container.glassfish.managed.ManagedContainerConfiguration
 */
public class EmbeddedContainerConfiguration implements ContainerConfiguration {

    private int bindHttpPort = Integer.parseInt(System.getProperty("glassfish.bindHttpPort", "8181"));
    private int bindHttpsPort = Integer.parseInt(System.getProperty("glassfish.bindHttpsPort", "8182"));
    private String instanceRoot = System.getProperty("glassfish.instanceRoot");
    private String installRoot = System.getProperty("glassfish.installRoot");
    private boolean configurationReadOnly = Boolean.parseBoolean(System.getProperty("glassfish.configurationReadOnly", "true"));
    private String configurationXml = System.getProperty("glassfish.configurationXml");
    private String resourcesXml = System.getProperty("glassfish.resourcesXml");
    private boolean cleanup = Boolean.parseBoolean(System.getProperty("glassfish.cleanup", "true"));

    /**
     * Validates the configuration properties.
     *
     * @throws ConfigurationException when a required property is missing or invalid
     */
    @Override
    public void validate() throws ConfigurationException {
        new GlassFishConfigProcessor().processConfig();
    }

    public int getBindHttpPort() {
        return bindHttpPort;
    }

    /**
     * @param bindHttpPort the port number of the http-listener for the embedded GlassFish server
     */
    public void setBindHttpPort(int bindHttpPort) {
        this.bindHttpPort = bindHttpPort;
    }

    public int getBindHttpsPort() {
        return bindHttpsPort;
    }

    /**
     * @param bindHttpsPort the port number of the https-listener for the embedded GlassFish server
     */
    public void setBindHttpsPort(int bindHttpsPort) {
        this.bindHttpsPort = bindHttpsPort;
    }

    public String getInstanceRoot() {
        return instanceRoot;
    }

    /**
     * @param instanceRoot the instance root directory, the parent of the GlassFish server instance directory
     */
    public void setInstanceRoot(String instanceRoot) {
        this.instanceRoot = instanceRoot;
    }

    public String getInstallRoot() {
        return installRoot;
    }

    /**
     * @param installRoot the GlassFish installation root directory
     */
    public void setInstallRoot(String installRoot) {
        this.installRoot = installRoot;
    }

    public boolean isConfigurationReadOnly() {
        return configurationReadOnly;
    }

    /**
     * @param configurationReadOnly whether GlassFish should write back changes to the configuration file
     */
    public void setConfigurationReadOnly(boolean configurationReadOnly) {
        this.configurationReadOnly = configurationReadOnly;
    }

    public String getConfigurationXml() {
        return configurationXml;
    }

    /**
     * @param configurationXml the location of the domain.xml configuration file
     */
    public void setConfigurationXml(String configurationXml) {
        this.configurationXml = configurationXml;
    }

    public boolean isCleanup() {
        return cleanup;
    }

    /**
     * @param cleanup whether Arquillian should clean up the instance root on shutdown
     */
    public void setCleanup(boolean cleanup) {
        this.cleanup = cleanup;
    }

    public String getResourcesXml() {
        return resourcesXml;
    }

    /**
     * @param resourcesXml a comma-separated list of GlassFish resources.xml files
     */
    public void setResourcesXml(String resourcesXml) {
        this.resourcesXml = resourcesXml;
    }

    public List<String> getResourcesXmlList() {
        if (resourcesXml == null) {
            return List.of();
        }
        return java.util.Arrays.stream(resourcesXml.split(","))
            .map(String::trim)
            .filter(resource -> !resource.isEmpty())
            .toList();
    }

    /**
     * Encapsulates the logic to verify and normalise the configuration properties.
     * Mutates the enclosing {@link EmbeddedContainerConfiguration} instance.
     */
    class GlassFishConfigProcessor {

        void processConfig() {
            verifyInstallRoot();
            verifyInstanceRoot();
            verifyConfigurationXml();
            verifyResourcesXml();
        }

        private void verifyInstallRoot() {
            if (installRoot == null) {
                return;
            }
            File installRootPath = new File(installRoot);
            if (!installRootPath.isDirectory()) {
                throw new IllegalArgumentException(
                    "The installRoot property should be a directory. Instead, it was a file: " + installRoot);
            }
            var requiredDirs = installRootPath.listFiles((dir, name) -> name.equals("domains") || name.equals("lib"));
            if (requiredDirs == null || requiredDirs.length != 2) {
                throw new IllegalArgumentException(
                    "The GlassFish installRoot directory does not appear to be valid. "
                        + "It does not contain the 'domains' and 'lib' sub-directories.");
            }
        }

        private void verifyInstanceRoot() {
            if (instanceRoot == null) {
                return;
            }
            File instanceRootPath = new File(instanceRoot);
            if (!instanceRootPath.isDirectory()) {
                throw new IllegalArgumentException(
                    "The instanceRoot property should be a directory. Instead, it was a file: " + instanceRoot);
            }
            var requiredDirs = instanceRootPath.listFiles((dir, name) -> name.equals("config") || name.equals("docroot"));
            if (requiredDirs == null || requiredDirs.length != 2) {
                throw new IllegalArgumentException(
                    "The GlassFish instanceRoot directory does not appear to be valid. "
                        + "It should contain the 'config' and 'docroot' sub-directories.");
            }
        }

        private void verifyConfigurationXml() {
            if (configurationXml == null) {
                return;
            }
            try {
                var configXmlPath = new File(configurationXml);
                if (!configXmlPath.exists()) {
                    throw new IllegalArgumentException(
                        "The configurationXml property does not appear to be a valid file path: " + configurationXml);
                }
                URI configXmlURI = configXmlPath.toURI();
                if (!configXmlURI.isAbsolute()) {
                    throw new IllegalArgumentException(
                        "The configurationXml property should contain a URI scheme.");
                }
            } catch (IllegalArgumentException argEx) {
                throw new IllegalArgumentException(
                    "A valid URI could not be composed from the provided configurationXml property.", argEx);
            }
        }

        private void verifyResourcesXml() {
            for (String resourceXml : getResourcesXmlList()) {
                File resourcesXmlPath = new File(resourceXml);
                if (!resourcesXmlPath.exists()) {
                    throw new IllegalArgumentException(
                        "The resourcesXml property does not appear to be a valid file path: " + resourceXml);
                }
            }
        }
    }
}
