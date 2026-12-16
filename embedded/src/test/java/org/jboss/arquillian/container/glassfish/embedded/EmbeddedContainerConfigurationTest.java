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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmbeddedContainerConfigurationTest {

    @AfterEach
    void clearSystemProperties() {
        System.clearProperty("glassfish.bindHttpPort");
        System.clearProperty("glassfish.bindHttpsPort");
        System.clearProperty("glassfish.instanceRoot");
        System.clearProperty("glassfish.installRoot");
        System.clearProperty("glassfish.configurationReadOnly");
        System.clearProperty("glassfish.configurationXml");
        System.clearProperty("glassfish.resourcesXml");
        System.clearProperty("glassfish.cleanup");
    }

    @Test
    void shouldUseDefaultValuesWhenNotSet() {
        var config = new EmbeddedContainerConfiguration();

        assertEquals(8181, config.getBindHttpPort());
        assertEquals(8182, config.getBindHttpsPort());
        assertNull(config.getInstallRoot());
        assertNull(config.getInstanceRoot());
        assertTrue(config.isConfigurationReadOnly());
        assertNull(config.getConfigurationXml());
        assertNull(config.getResourcesXml());
        assertTrue(config.isCleanup());
        assertEquals(0, config.getResourcesXmlList().size());
    }

    @Test
    void shouldReadValuesFromSystemProperties() {
        System.setProperty("glassfish.bindHttpPort", "8080");
        System.setProperty("glassfish.bindHttpsPort", "8443");
        System.setProperty("glassfish.installRoot", "/opt/glassfish8");
        System.setProperty("glassfish.instanceRoot", "/opt/glassfish8/domains/domain1");
        System.setProperty("glassfish.configurationReadOnly", "false");
        System.setProperty("glassfish.configurationXml", "/opt/glassfish8/domains/domain1/config/domain.xml");
        System.setProperty("glassfish.resourcesXml", "/opt/glassfish8/domains/domain1/config/glassfish-resources.xml");
        System.setProperty("glassfish.cleanup", "false");

        var config = new EmbeddedContainerConfiguration();

        assertEquals(8080, config.getBindHttpPort());
        assertEquals(8443, config.getBindHttpsPort());
        assertEquals("/opt/glassfish8", config.getInstallRoot());
        assertEquals("/opt/glassfish8/domains/domain1", config.getInstanceRoot());
        assertFalse(config.isConfigurationReadOnly());
        assertEquals("/opt/glassfish8/domains/domain1/config/domain.xml", config.getConfigurationXml());
        assertEquals("/opt/glassfish8/domains/domain1/config/glassfish-resources.xml", config.getResourcesXml());
        assertFalse(config.isCleanup());
    }

    @Test
    void shouldParseResourcesXmlList() {
        var config = new EmbeddedContainerConfiguration();
        config.setResourcesXml("/opt/glassfish8/domains/domain1/config/glassfish-resources.xml,/opt/other/resources.xml");

        var list = config.getResourcesXmlList();
        assertEquals(2, list.size());
        assertEquals("/opt/glassfish8/domains/domain1/config/glassfish-resources.xml", list.get(0));
        assertEquals("/opt/other/resources.xml", list.get(1));
    }

    @Test
    void shouldReturnEmptyListWhenResourcesXmlIsNull() {
        var config = new EmbeddedContainerConfiguration();

        assertEquals(0, config.getResourcesXmlList().size());
    }
}
