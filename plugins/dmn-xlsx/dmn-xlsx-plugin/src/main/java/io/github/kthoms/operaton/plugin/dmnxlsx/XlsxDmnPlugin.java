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
import io.github.kthoms.operaton.plugin.dmnxlsx.converter.Layout;
import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.persistence.deploy.Deployer;

/**
 * Process engine plugin that converts Excel workbooks in a deployment into DMN decision tables, so
 * they deploy and evaluate like {@code .dmn} files.
 *
 * <p>A resource whose name ends with {@link #getResourceSuffix() the resource suffix} (default
 * {@code .dmn.xlsx}) is converted when a deployment is created; the generated resource is named
 * after it ({@code discount.dmn.xlsx} becomes {@code discount.dmn}) and stored with the
 * deployment. A file {@code <workbook>.yaml} in the same deployment overrides the settings for that
 * workbook. A workbook that cannot be converted fails the whole deployment. The plugin is
 * registered ahead of the engine's own deployers through {@code customPreDeployers}.
 */
public class XlsxDmnPlugin extends AbstractProcessEnginePlugin {

    /** Default resource suffix of workbooks to convert. */
    public static final String DEFAULT_RESOURCE_SUFFIX = ".dmn.xlsx";

    /** Default for {@link #getMaxWorkbookBytes()}: 10 MiB. */
    public static final long DEFAULT_MAX_WORKBOOK_BYTES = 10L * 1024 * 1024;

    private String resourceSuffix = DEFAULT_RESOURCE_SUFFIX;
    private long maxWorkbookBytes = DEFAULT_MAX_WORKBOOK_BYTES;
    private String historyTimeToLive = ConversionOptions.DEFAULT_HISTORY_TIME_TO_LIVE;
    private String layout = Layout.SIMPLE.name();

    /** Resources ending with this (ignoring case, must end with {@code .xlsx}) are converted. */
    public String getResourceSuffix() {
        return resourceSuffix;
    }

    public void setResourceSuffix(String resourceSuffix) {
        this.resourceSuffix = resourceSuffix;
    }

    /** History time to live of generated decisions: an ISO-8601 duration, a number of days, or empty. */
    public String getHistoryTimeToLive() {
        return historyTimeToLive;
    }

    public void setHistoryTimeToLive(String historyTimeToLive) {
        this.historyTimeToLive = historyTimeToLive;
    }

    /** Default layout of workbooks: {@code simple} or {@code advanced}. */
    public String getLayout() {
        return layout;
    }

    public void setLayout(String layout) {
        this.layout = layout;
    }

    /**
     * Largest workbook in bytes that is converted; a bigger one fails the deployment before it is
     * parsed, because a workbook expands to a much larger in-memory model inside the engine.
     */
    public long getMaxWorkbookBytes() {
        return maxWorkbookBytes;
    }

    public void setMaxWorkbookBytes(long maxWorkbookBytes) {
        this.maxWorkbookBytes = maxWorkbookBytes;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        Layout defaultLayout;
        try {
            defaultLayout = Layout.valueOf(String.valueOf(layout).trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("dmn-xlsx: layout must be simple or advanced, not '" + layout + "'", e);
        }
        if (defaultLayout == Layout.STATIC) {
            throw new IllegalArgumentException(
                    "dmn-xlsx: the default layout cannot be static, name the columns in a <workbook>.yaml file");
        }
        ConversionOptions defaults =
                ConversionOptions.defaults().withLayout(defaultLayout).withHistoryTimeToLive(historyTimeToLive);
        XlsxDeployer deployer = new XlsxDeployer(resourceSuffix, defaults, maxWorkbookBytes);

        List<Deployer> deployers = new ArrayList<>();
        if (configuration.getCustomPreDeployers() != null) {
            deployers.addAll(configuration.getCustomPreDeployers());
        }
        deployers.add(deployer);
        configuration.setCustomPreDeployers(deployers);
    }
}
