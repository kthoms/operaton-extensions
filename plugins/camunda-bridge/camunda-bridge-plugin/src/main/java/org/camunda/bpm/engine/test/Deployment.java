// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.camunda.bpm.engine.test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/**
 * Deploys the given classpath resources before a test and deletes the deployment after it, as Camunda 7's test API
 * declares it. {@code ProcessEngineRule} and {@code ProcessEngineExtension} of the bridge read it from the test method
 * (or the test class, up its superclasses) and deploy to the Operaton engine. Without resources the deployment is
 * {@code <package>/<TestClass>.<method>.bpmn20.xml} (or {@code .bpmn}) for a method, {@code <TestClass>.bpmn20.xml}
 * for a class.
 */
@Retention(RetentionPolicy.RUNTIME)
public @interface Deployment {

    /** Classpath resources to deploy; empty for the resource named after the test. */
    String[] resources() default {};
}
