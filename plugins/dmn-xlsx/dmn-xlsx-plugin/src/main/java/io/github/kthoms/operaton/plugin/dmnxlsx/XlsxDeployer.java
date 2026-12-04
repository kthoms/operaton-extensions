/*
 * Modifications Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported from https://github.com/camunda-community-hub/camunda-dmn-xlsx (Apache-2.0)
 */

package io.github.kthoms.operaton.plugin.dmnxlsx;

import io.github.kthoms.operaton.plugin.dmnxlsx.converter.ConversionOptions;
import io.github.kthoms.operaton.plugin.dmnxlsx.converter.XlsxConverter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.persistence.deploy.Deployer;
import org.operaton.bpm.engine.impl.persistence.entity.DeploymentEntity;
import org.operaton.bpm.engine.impl.persistence.entity.ResourceEntity;
import org.operaton.bpm.model.dmn.Dmn;
import org.operaton.bpm.model.dmn.DmnModelInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pre-deployer: converts every workbook resource of a new deployment into a DMN resource and adds
 * it to the deployment, where the engine's own DMN deployer picks it up. Runs ahead of the
 * default deployers ({@code ProcessEngineConfigurationImpl#customPreDeployers}). Immutable and
 * thread-safe.
 */
public class XlsxDeployer implements Deployer {

    private static final Logger LOG = LoggerFactory.getLogger(XlsxDeployer.class);

    static final String XLSX = ".xlsx";
    static final String SIDECAR_SUFFIX = ".yaml";

    private final String resourceSuffix;
    private final ConversionOptions defaults;
    private final long maxWorkbookBytes;

    /** As {@link #XlsxDeployer(String, ConversionOptions, long)} with {@link XlsxDmnPlugin#DEFAULT_MAX_WORKBOOK_BYTES}. */
    public XlsxDeployer(String resourceSuffix, ConversionOptions defaults) {
        this(resourceSuffix, defaults, XlsxDmnPlugin.DEFAULT_MAX_WORKBOOK_BYTES);
    }

    /**
     * @param resourceSuffix resources whose name ends with it (ignoring case) are converted; must
     *     end with {@code .xlsx}
     * @param defaults conversion settings used unless a sidecar file overrides them
     * @param maxWorkbookBytes a workbook larger than this fails the deployment before it is parsed;
     *     must be positive
     */
    public XlsxDeployer(String resourceSuffix, ConversionOptions defaults, long maxWorkbookBytes) {
        if (maxWorkbookBytes <= 0) {
            throw new IllegalArgumentException("maxWorkbookBytes must be positive, not " + maxWorkbookBytes);
        }
        this.maxWorkbookBytes = maxWorkbookBytes;
        if (resourceSuffix == null || !resourceSuffix.toLowerCase(Locale.ROOT).endsWith(XLSX)) {
            throw new IllegalArgumentException(
                    "resourceSuffix must end with " + XLSX + ", not '" + resourceSuffix + "'");
        }
        if (defaults == null) {
            throw new IllegalArgumentException("defaults must not be null");
        }
        this.resourceSuffix = resourceSuffix.toLowerCase(Locale.ROOT);
        this.defaults = defaults;
    }

    @Override
    public void deploy(DeploymentEntity deployment) {
        if (!deployment.isNew()) {
            // the generated DMN resources were stored with the first deployment
            return;
        }
        List<ResourceEntity> workbooks = new ArrayList<>();
        for (ResourceEntity resource : deployment.getResources().values()) {
            if (handles(resource.getName())) {
                workbooks.add(resource);
            }
        }
        for (ResourceEntity resource : deployment.getResources().values()) {
            String name = resource.getName();
            if (name != null && name.toLowerCase(Locale.ROOT).endsWith(resourceSuffix + SIDECAR_SUFFIX)) {
                String workbookName = name.substring(0, name.length() - SIDECAR_SUFFIX.length());
                if (deployment.getResource(workbookName) == null) {
                    throw new ProcessEngineException("DMN from Excel: settings file '" + name + "' has no workbook '"
                            + workbookName + "' in the deployment");
                }
            }
        }
        for (ResourceEntity workbook : workbooks) {
            String dmnName = dmnResourceName(workbook.getName());
            byte[] converted = convert(deployment, workbook);
            ResourceEntity existing = deployment.getResource(dmnName);
            if (existing != null) {
                // a redeployment (Cockpit, REST, addDeploymentResources) copies the stored generated .dmn
                if (Arrays.equals(existing.getBytes(), converted)) {
                    LOG.info(
                            "DMN from Excel: '{}' is already present and identical to the conversion of '{}'",
                            dmnName,
                            workbook.getName());
                    continue;
                }
                throw new ProcessEngineException("DMN from Excel: cannot convert '" + workbook.getName() + "' to '"
                        + dmnName + "', the deployment already contains a different resource with that name");
            }
            ResourceEntity dmn = new ResourceEntity();
            dmn.setName(dmnName);
            dmn.setBytes(converted);
            dmn.setDeploymentId(deployment.getId());
            dmn.setGenerated(true);
            Context.getCommandContext().getResourceManager().insert(dmn);
            deployment.addResource(dmn);
            LOG.info("DMN from Excel: converted '{}' to '{}'", workbook.getName(), dmnName);
        }
    }

    boolean handles(String resourceName) {
        return resourceName != null && resourceName.toLowerCase(Locale.ROOT).endsWith(resourceSuffix);
    }

    /** {@code a.dmn.xlsx} becomes {@code a.dmn}, {@code a.xlsx} becomes {@code a.dmn}. */
    static String dmnResourceName(String workbookName) {
        String base = workbookName.substring(0, workbookName.length() - XLSX.length());
        return base.toLowerCase(Locale.ROOT).endsWith(".dmn") ? base : base + ".dmn";
    }

    private byte[] convert(DeploymentEntity deployment, ResourceEntity workbook) {
        try {
            if (workbook.getBytes().length > maxWorkbookBytes) {
                throw new IllegalArgumentException("the workbook has " + workbook.getBytes().length
                        + " bytes, more than the limit of " + maxWorkbookBytes + " bytes (maxWorkbookBytes)");
            }
            ConversionOptions options = defaults;
            ResourceEntity sidecar = deployment.getResource(workbook.getName() + SIDECAR_SUFFIX);
            if (sidecar != null) {
                options = SidecarSettings.apply(sidecar.getBytes(), defaults);
            }
            DmnModelInstance model = new XlsxConverter(options).convert(new ByteArrayInputStream(workbook.getBytes()));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Dmn.writeModelToStream(out, model);
            return out.toByteArray();
        } catch (RuntimeException e) {
            throw new ProcessEngineException(
                    "DMN from Excel: cannot convert '" + workbook.getName() + "': " + e.getMessage(), e);
        }
    }
}
