/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.components.partition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import java.io.InputStream;
import java.net.URL;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.shared.SlotUtils;
import com.vaadin.flow.di.Lookup;
import com.vaadin.flow.function.DeploymentConfiguration;
import com.vaadin.flow.server.DefaultDeploymentConfiguration;
import com.vaadin.flow.server.PwaRegistry;
import com.vaadin.flow.server.RouteRegistry;
import com.vaadin.flow.server.VaadinContext;
import com.vaadin.flow.server.VaadinRequest;
import com.vaadin.flow.server.VaadinService;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.server.WrappedSession;
import com.vaadin.flow.server.startup.ApplicationConfiguration;
import com.vaadin.flow.signals.local.ValueSignal;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link Partition}.
 */
@SuppressWarnings("null")
class PartitionTest {

    private ClusterData cluster(String name, int vectorCount) {
        return new ClusterData(name, 1.0, 0.5, vectorCount,
                new CentroidData(new double[] { 1.0, 0.0 }));
    }

    @Test
    void setModelPushesHeaderMetrics() {
        PartitionModel model = new PartitionModel(
                1234.5,
                3,
                90,
                2.75,
                List.of(cluster("a", 30), cluster("b", 30), cluster("c", 30)));
        Partition partition = new Partition();
        partition.setModel(model);

        assertEquals(1234.5, partition.getElement()
                .getProperty("stochasticComplexity", Double.NaN));
        assertEquals(3, partition.getElement().getProperty("clusterCount", -1));
        assertEquals(90, partition.getElement().getProperty("vectorCount", -1));
        assertEquals(2.75, partition.getElement()
                .getProperty("overallDistortion", Double.NaN));
    }

    @Test
    void setModelRejectsNull() {
        Partition partition = new Partition();
        assertThrows(IllegalArgumentException.class,
                () -> partition.setModel(null));
    }

    @Test
    void setModelBuildsClustersInBodySlot() {
        PartitionModel model = new PartitionModel(
                10.0,
                2,
                4,
                Double.NaN,
                List.of(cluster("a", 2), cluster("b", 2)));
        Partition partition = new Partition();
        partition.setModel(model);

        long count = SlotUtils.getElementsInSlot(partition, Partition.SLOT_BODY)
                .filter(e -> e.getComponent().isPresent())
                .count();
        assertEquals(2, count);
    }

    @Test
    void setModelClearsBodyWhenNoClusters() {
        PartitionModel model = new PartitionModel(5.0);
        Partition partition = new Partition();
        partition.setModel(model);

        long count = SlotUtils.getElementsInSlot(partition, Partition.SLOT_BODY)
                .filter(e -> e.getComponent().isPresent())
                .count();
        assertEquals(0, count);
    }

    @Test
    void addClusterAppendsToBody() {
        Partition partition = new Partition();
        Cluster first = new Cluster(cluster("a", 1));
        Cluster second = new Cluster(cluster("b", 1));
        partition.addCluster(first);
        partition.addCluster(second);

        assertEquals(2, partition.getClusterCount());
    }

    @Test
    void addClusterRejectsNull() {
        Partition partition = new Partition();
        assertThrows(IllegalArgumentException.class,
                () -> partition.addCluster(null));
    }

    @Test
    void getClusterCountCountsOnlyComponentBackedElements() {
        Partition partition = new Partition();
        Cluster cluster = new Cluster(cluster("a", 1));
        com.vaadin.flow.dom.Element plain = new com.vaadin.flow.dom.Element(
                "div");
        partition.addCluster(cluster);
        SlotUtils.addToSlot(partition, Partition.SLOT_BODY, plain);

        assertEquals(1, partition.getClusterCount());
    }

    @Test
    void settersExposeHeaderMetrics() {
        Partition partition = new Partition();
        partition.setStochasticComplexity(99.0);
        partition.setClusterCount(5);
        partition.setVectorCount(200);
        partition.setOverallDistortion(1.25);

        assertEquals(99.0, partition.getElement()
                .getProperty("stochasticComplexity", Double.NaN));
        assertEquals(5, partition.getElement().getProperty("clusterCount", -1));
        assertEquals(200,
                partition.getElement().getProperty("vectorCount", -1));
        assertEquals(1.25, partition.getElement()
                .getProperty("overallDistortion", Double.NaN));
    }

    @Test
    void setModelOverwritesExistingClusters() {
        Partition partition = new Partition();
        partition.addCluster(new Cluster(cluster("old", 1)));
        partition.setModel(new PartitionModel(
                1.0,
                1,
                2,
                Double.NaN,
                List.of(cluster("new", 2))));

        assertEquals(1, partition.getClusterCount());
    }

    @Test
    void bindPartitionModelSetsPropertyOnElement() {
        Partition partition = new Partition();
        ValueSignal<PartitionModel> signal = new ValueSignal<>(
                new PartitionModel(5.0));

        partition.bindPartitionModel(signal);

        org.junit.jupiter.api.Assertions.assertTrue(partition.getElement()
                .hasProperty(Partition.PROPERTY_MODEL));
    }

    @Test
    void setModelUpdatesBoundSignal() {
        Partition partition = new Partition();
        ValueSignal<PartitionModel> signal = new ValueSignal<>(
                new PartitionModel(1.0));
        partition.bindPartitionModel(signal);

        PartitionModel updated = new PartitionModel(
                42.0,
                2,
                8,
                Double.NaN,
                List.of(cluster("a", 4), cluster("b", 4)));
        partition.setModel(updated);

        assertEquals(updated, signal.peek());
    }

    @Test
    void setModelUsesSignalPathWhenBound() {
        Partition partition = new Partition();
        ValueSignal<PartitionModel> signal = new ValueSignal<>(
                new PartitionModel(1.0));
        partition.bindPartitionModel(signal);
        partition.setModel(new PartitionModel(
                42.0,
                2,
                8,
                Double.NaN,
                List.of(cluster("a", 4), cluster("b", 4))));

        // Header metrics travel inside the bound object, not as individual
        // scalar properties.
        assertEquals(Double.NaN,
                partition.getElement().getProperty("stochasticComplexity",
                        Double.NaN));
    }

    @Test
    void bindPartitionModelNullClearsBoundSignal() {
        Partition partition = new Partition();
        ValueSignal<PartitionModel> signal = new ValueSignal<>(
                new PartitionModel(1.0));
        partition.bindPartitionModel(signal);

        partition.bindPartitionModel((ValueSignal<PartitionModel>) null);

        // After unbinding, setModel falls back to pushing scalar properties
        // because no signal is bound anymore.
        partition.setModel(new PartitionModel(42.0));
        assertEquals(42.0, partition.getElement()
                .getProperty("stochasticComplexity", Double.NaN));
    }

    @Test
    void signalSetPropagatesToComponentAutomatically() {
        PartitionModel model = new PartitionModel(
                10.0,
                2,
                4,
                Double.NaN,
                List.of(cluster("a", 2), cluster("b", 2)));
        ValueSignal<PartitionModel> signal = new ValueSignal<>(model);
        Partition partition = new Partition();
        partition.bindPartitionModel(signal);

        // Since Flow 25.4, a component-scoped effect re-runs inline on a
        // signal change only when the UI is current *and* its session is
        // locked by this thread (UIInternals.isCurrentAndLocked(), new in
        // 25.4). Before that the effect dispatcher only compared
        // UI.getCurrent() with the UI, so a bare new UI() was enough and
        // the reactivity assertion passed without any session involved.
        // Replicate the real request context here: give the UI a service,
        // a VaadinSession carrying the service's lock attribute, hold that
        // lock on this thread, then make the UI current. This mirrors what
        // the browserless-test environment provides automatically; doing it
        // by hand keeps this component test free of the full harness.
        WrappedSession wrappedSession = newInMemoryWrappedSession();
        ReentrantLock lock = new ReentrantLock();
        wrappedSession.setAttribute(TEST_SERVICE_NAME + ".lock", lock);
        VaadinService service = createTestVaadinService();
        VaadinSession session = new VaadinSession(service);
        // Lock before refreshTransients(): its assertion requires the lock
        // already held by this thread when the session adopts it.
        lock.lock();
        try {
            session.refreshTransients(wrappedSession, service);
            UI ui = new UI();
            ui.setId("reactive");
            ui.getInternals().setSession(session);
            ui.getElement().appendChild(partition.getElement());
            UI.setCurrent(ui);

            // Directly change the bound value; no setModel() call is made.
            PartitionModel updated = new PartitionModel(
                    20.0,
                    3,
                    6,
                    Double.NaN,
                    List.of(cluster("a", 2), cluster("b", 2),
                            cluster("c", 2)));
            signal.set(updated);

            // Clusters are rebuilt reactively through the bound signal effect.
            assertEquals(3, partition.getClusterCount());
        } finally {
            lock.unlock();
            UI.setCurrent(null);
        }
    }

    /**
     * Service name used for the test VaadinService; also defines the session
     * attribute carrying its lock (see
     * {@link #signalSetPropagatesToComponentAutomatically()}).
     */
    private static final String TEST_SERVICE_NAME = "partitionTestService";

    /** Creates a minimal in-memory {@link WrappedSession} for the test. */
    private static WrappedSession newInMemoryWrappedSession() {
        Map<String, Object> attributes = new HashMap<>();
        return new WrappedSession() {
            @Override
            public int getMaxInactiveInterval() {
                return -1;
            }

            @Override
            public Object getAttribute(String name) {
                return attributes.get(name);
            }

            @Override
            public void setAttribute(String name, Object value) {
                if (value == null) {
                    attributes.remove(name);
                } else {
                    attributes.put(name, value);
                }
            }

            @Override
            public Set<String> getAttributeNames() {
                return new HashSet<>(attributes.keySet());
            }

            @Override
            public void invalidate() {
                attributes.clear();
            }

            @Override
            public boolean isNew() {
                return true;
            }

            @Override
            public void removeAttribute(String name) {
                attributes.remove(name);
            }

            @Override
            public void setMaxInactiveInterval(int interval) {
                // Not needed in this test.
            }

            @Override
            public String getId() {
                return "test-session";
            }

            @Override
            public long getCreationTime() {
                return System.currentTimeMillis();
            }

            @Override
            public long getLastAccessedTime() {
                return System.currentTimeMillis();
            }
        };
    }

    /**
     * Creates a bare {@link VaadinService} backed by an in-memory
     * {@link VaadinContext} and a dummy {@link ApplicationConfiguration}, so
     * that a {@link VaadinSession} built on it can be locked and used as the
     * "current UI session" context for signal effects. Only what attaching
     * components and resolving the deployment configuration needs is
     * implemented; everything else returns defaults.
     */
    private static VaadinService createTestVaadinService() {
        Map<Class<?>, Object> contextAttributes = new HashMap<>();
        VaadinContext context = new VaadinContext() {
            @Override
            public synchronized <T> T getAttribute(Class<T> type,
                    Supplier<T> defaultValueSupplier) {
                Object value = contextAttributes.get(type);
                if (value == null && defaultValueSupplier != null) {
                    value = defaultValueSupplier.get();
                    contextAttributes.put(type, value);
                }
                return type.cast(value);
            }

            @Override
            public synchronized <T> void setAttribute(Class<T> clazz, T value) {
                contextAttributes.put(clazz, value);
            }

            @Override
            public synchronized void removeAttribute(Class<?> clazz) {
                contextAttributes.remove(clazz);
            }

            @Override
            public Enumeration<String> getContextParameterNames() {
                return Collections.emptyEnumeration();
            }

            @Override
            public String getContextParameter(String name) {
                return null;
            }
        };
        ApplicationConfiguration applicationConfiguration = new ApplicationConfiguration() {
            @Override
            public boolean isProductionMode() {
                return false;
            }

            @Override
            public boolean isDevModeSessionSerializationEnabled() {
                return true;
            }

            @Override
            public String getStringProperty(String name,
                    String defaultValue) {
                return defaultValue;
            }

            @Override
            public boolean getBooleanProperty(String name,
                    boolean defaultValue) {
                return defaultValue;
            }

            @Override
            public Enumeration<String> getPropertyNames() {
                return Collections.emptyEnumeration();
            }

            @Override
            public VaadinContext getContext() {
                return context;
            }
        };
        // Pre-register the attributes FeatureFlags.get(context) looks up: a
        // non-null Lookup (its loadProperties() would dereference a null one)
        // and the application configuration itself.
        contextAttributes.put(Lookup.class, Lookup.of(new Object()));
        contextAttributes.put(ApplicationConfiguration.class,
                applicationConfiguration);

        DeploymentConfiguration configuration = new DefaultDeploymentConfiguration(
                applicationConfiguration, PartitionTest.class,
                new Properties());
        return new VaadinService(configuration) {
            @Override
            public String getServiceName() {
                return TEST_SERVICE_NAME;
            }

            @Override
            protected RouteRegistry getRouteRegistry() {
                return null;
            }

            @Override
            protected PwaRegistry getPwaRegistry() {
                return null;
            }

            @Override
            public String getContextRootRelativePath(VaadinRequest request) {
                return "./";
            }

            @Override
            public String getMimeType(String resourceName) {
                return null;
            }

            @Override
            public boolean requestCanCreateSession(VaadinRequest request) {
                return true;
            }

            @Override
            public String getMainDivId(VaadinSession session,
                    VaadinRequest request) {
                return "VAADIN";
            }

            @Override
            public URL getStaticResource(String url) {
                return null;
            }

            @Override
            public URL getResource(String url) {
                return null;
            }

            @Override
            public InputStream getResourceAsStream(String url) {
                return null;
            }

            @Override
            public String resolveResource(String url) {
                return url;
            }

            @Override
            protected VaadinContext constructVaadinContext() {
                throw new UnsupportedOperationException(
                        "Not needed in this test");
            }
        };
    }
}
