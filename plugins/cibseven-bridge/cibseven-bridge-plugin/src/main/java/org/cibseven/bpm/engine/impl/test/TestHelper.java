// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.impl.test;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.TestSupport;
import java.util.Objects;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.test.Deployment;

/**
 * The part of CIB seven's test helper that released extensions call: deploying the {@link Deployment} of a test and
 * deleting that deployment again and the engine of a configuration resource (the Cucumber plugin of platform-scenario
 * does all three around each scenario), over the
 * Operaton engine behind the CIB seven one. The helper's other static members (database and cache checks, schema
 * handling, job executor waiting) are not part of the bridge: a caller of one gets a {@code NoSuchMethodError}.
 */
public final class TestHelper {

    private TestHelper() {}

    /**
     * Deploys the resources of the {@code @Deployment} on the test method, or else on the test class (up its
     * superclasses), as CIB seven does; {@code null} when there is none. {@code parameterTypes} are only the method's
     * signature in CIB seven and are not needed to find the method here.
     */
    public static String annotationDeploymentSetUp(
            ProcessEngine processEngine,
            Class<?> testClass,
            String methodName,
            Deployment deploymentAnnotation,
            Class<?>... parameterTypes) {
        Objects.requireNonNull(processEngine, "processEngine");
        return TestSupport.deploy(operaton(processEngine), testClass, methodName, deploymentAnnotation);
    }

    /** Deletes the deployment {@code annotationDeploymentSetUp} made (the id must not be {@code null}: Operaton rejects it). */
    public static void annotationDeploymentTearDown(
            ProcessEngine processEngine, String deploymentId, Class<?> testClass, String methodName) {
        Objects.requireNonNull(processEngine, "processEngine");
        deleteDeployment(processEngine, deploymentId);
    }

    /** Deletes the deployment with its process instances, history and jobs (the id must not be {@code null}: Operaton rejects it). */
    public static void deleteDeployment(ProcessEngine processEngine, String deploymentId) {
        Objects.requireNonNull(processEngine, "processEngine");
        org.operaton.bpm.engine.impl.test.TestHelper.deleteDeployment(operaton(processEngine), deploymentId);
    }

    /**
     * The engine built from the configuration resource (the Spring beans XML, an Operaton or a CIB seven configuration),
     * with the bridge plugin added, built once per resource and kept in the {@code ProcessEngines} registry, as
     * {@code ProcessEngineRule} does.
     */
    public static ProcessEngine getProcessEngine(String configurationResource) {
        Objects.requireNonNull(configurationResource, "configurationResource");
        return Bridge.toForeign(TestSupport.engine(configurationResource), ProcessEngine.class);
    }

    private static org.operaton.bpm.engine.ProcessEngine operaton(ProcessEngine foreign) {
        return Bridge.toOperaton(foreign, org.operaton.bpm.engine.ProcessEngine.class);
    }
}
