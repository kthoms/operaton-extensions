// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions
// authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.spring;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.FacadeConstruction;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.NotImplemented;
import javax.sql.DataSource;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.springframework.core.io.Resource;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * CIB seven's Spring-transaction configuration, over Operaton's {@code SpringTransactionsProcessEngineConfiguration}:
 * the data source, the transaction manager and the auto-deployment settings are the Operaton configuration's. CIB
 * seven's protected fields of these members ({@code transactionManager}, {@code deploymentName},
 * {@code deploymentResources}, {@code deploymentTenantId}, {@code deployChangedOnly}) are not declared, so a subclass
 * that reads or writes one fails with {@code NoSuchFieldError} instead of having no effect.
 */
public class SpringTransactionsProcessEngineConfiguration extends ProcessEngineConfigurationImpl {

    public SpringTransactionsProcessEngineConfiguration() {
        throw NotImplemented.of(SpringTransactionsProcessEngineConfiguration.class, "<init>");
    }

    /** The constructor of a hosted subclass or of a view: see {@link ProcessEngineConfigurationImpl}'s. */
    protected SpringTransactionsProcessEngineConfiguration(
            FacadeConstruction facadeConstruction,
            org.operaton.bpm.engine.spring.SpringTransactionsProcessEngineConfiguration host) {
        super(facadeConstruction, host);
    }

    private org.operaton.bpm.engine.spring.SpringTransactionsProcessEngineConfiguration operaton() {
        return (org.operaton.bpm.engine.spring.SpringTransactionsProcessEngineConfiguration)
                ProcessEngineConfigurationImpl.operatonOf(this);
    }

    public ProcessEngineConfigurationImpl setDataSource(DataSource dataSource) {
        try {
            operaton().setDataSource(dataSource);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
        return this;
    }

    public PlatformTransactionManager getTransactionManager() {
        try {
            return operaton().getTransactionManager();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    public void setTransactionManager(PlatformTransactionManager transactionManager) {
        try {
            operaton().setTransactionManager(transactionManager);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    public String getDeploymentName() {
        try {
            return operaton().getDeploymentName();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    public void setDeploymentName(String deploymentName) {
        try {
            operaton().setDeploymentName(deploymentName);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    public Resource[] getDeploymentResources() {
        try {
            return operaton().getDeploymentResources();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    public void setDeploymentResources(Resource[] deploymentResources) {
        try {
            operaton().setDeploymentResources(deploymentResources);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    public String getDeploymentTenantId() {
        try {
            return operaton().getDeploymentTenantId();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    public void setDeploymentTenantId(String deploymentTenantId) {
        try {
            operaton().setDeploymentTenantId(deploymentTenantId);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    public boolean isDeployChangedOnly() {
        try {
            return operaton().isDeployChangedOnly();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    public void setDeployChangedOnly(boolean deployChangedOnly) {
        try {
            operaton().setDeployChangedOnly(deployChangedOnly);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }
}
