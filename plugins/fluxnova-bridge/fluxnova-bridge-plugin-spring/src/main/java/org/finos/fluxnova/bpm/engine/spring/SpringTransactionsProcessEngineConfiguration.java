// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.spring;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.NotImplemented;
import javax.sql.DataSource;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.springframework.core.io.Resource;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Fluxnova 7's Spring-transaction configuration, over Operaton's {@code SpringTransactionsProcessEngineConfiguration}:
 * the data source, the transaction manager and the auto-deployment settings are the Operaton configuration's. Fluxnova
 *  7's protected fields of these members ({@code transactionManager}, {@code deploymentName},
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

    /**
     * Sets the data source on the Operaton configuration, which wraps it in a {@code TransactionAwareDataSourceProxy}
     * (as Camunda 7.24's does), and keeps the mirrored protected {@code dataSource} field in step with that proxy:
     * before {@code init()} the getter reads the field, and {@code init()} copies the field onto the host, so a field
     * left behind would hide the setter's value or overwrite it.
     */
    @Override
    public ProcessEngineConfigurationImpl setDataSource(DataSource dataSource) {
        try {
            operaton().setDataSource(dataSource);
            this.dataSource = operaton().getDataSource();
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

    /** Fluxnova 7 only (3.0.0+), absent from Camunda 7.24; no verified family references either. */
    @Override
    protected java.util.Collection<? extends org.finos.fluxnova.bpm.engine.impl.interceptor.CommandInterceptor>
            getDefaultCommandInterceptorsTxRequired() {
        throw NotImplemented.of(
                SpringTransactionsProcessEngineConfiguration.class, "getDefaultCommandInterceptorsTxRequired");
    }

    @Override
    protected java.util.Collection<? extends org.finos.fluxnova.bpm.engine.impl.interceptor.CommandInterceptor>
            getDefaultCommandInterceptorsTxRequiresNew() {
        throw NotImplemented.of(
                SpringTransactionsProcessEngineConfiguration.class, "getDefaultCommandInterceptorsTxRequiresNew");
    }
}
