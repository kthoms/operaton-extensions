/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. Camunda licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-template-engines-jsr223 (Apache-2.0)
 * Changes: restructured on TemplateScriptEngine, strict references, classpath-only resource loader,
 * secure introspection, thread-safe initialisation, errors with the cause attached.
 */
package io.github.kthoms.operaton.plugin.templateengines;

import java.util.List;

/**
 * {@link javax.script.ScriptEngineFactory} of the Velocity template engine, registered under the names
 * {@code velocity} and {@code Velocity}.
 *
 * @author Sebastian Menski (original)
 */
public class VelocityScriptEngineFactory extends TemplateScriptEngineFactory {

    public static final String NAME = "velocity";

    public VelocityScriptEngineFactory() {
        super(NAME, List.of(NAME, "Velocity"), List.of("vm"), org.apache.velocity.app.VelocityEngine.class);
    }

    @Override
    public String getMethodCallSyntax(String object, String method, String... args) {
        return "$" + object + "." + method + "(" + String.join(", ", args) + ")";
    }

    @Override
    public javax.script.ScriptEngine getScriptEngine() {
        return new VelocityScriptEngine(this);
    }
}
