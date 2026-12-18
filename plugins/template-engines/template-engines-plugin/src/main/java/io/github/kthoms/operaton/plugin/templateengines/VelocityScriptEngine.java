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

import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import javax.script.Bindings;
import javax.script.ScriptEngineFactory;
import org.apache.velocity.VelocityContext;
import org.apache.velocity.app.VelocityEngine;
import org.apache.velocity.runtime.RuntimeConstants;
import org.apache.velocity.runtime.resource.loader.ClasspathResourceLoader;
import org.apache.velocity.util.introspection.SecureUberspector;

/**
 * JSR 223 compatible wrapper for the Velocity template engine ({@code scriptFormat="velocity"}).
 *
 * <p>The engine is configured to fail loudly and to keep a template inside what it may read:
 *
 * <ul>
 *   <li>strict references and strict math: a {@code $reference} that is not bound, or arithmetic on something that is
 *       not a number, is an error, not the literal text {@code $name} or a silent {@code 0};
 *   <li>{@code #parse} and {@code #include} read from the class path only, never from the file system;
 *   <li>the secure uberspector: templates cannot reach {@code Class}, {@code ClassLoader} or {@code Thread}.
 * </ul>
 *
 * @author Sebastian Menski (original)
 */
public class VelocityScriptEngine extends TemplateScriptEngine {

    private volatile VelocityEngine velocityEngine;

    public VelocityScriptEngine() {
        this(new VelocityScriptEngineFactory());
    }

    public VelocityScriptEngine(ScriptEngineFactory scriptEngineFactory) {
        super(scriptEngineFactory);
    }

    /**
     * The template evaluates in a context of its own on top of the bindings: {@code #set} stays local to the
     * evaluation instead of writing into the bindings, where the process engine may store it as a process variable.
     */
    @Override
    protected String render(Reader template, Bindings variables, String name) throws IOException {
        StringWriter writer = new StringWriter();
        VelocityContext local = new VelocityContext(new VelocityContext(variables));
        boolean rendered = velocityEngine().evaluate(local, writer, name, template);
        if (!rendered) {
            throw new IllegalStateException("velocity did not render the template");
        }
        writer.flush();
        return writer.toString();
    }

    /** Initialised on first use, so that a failure surfaces from the evaluation that needs it. */
    private VelocityEngine velocityEngine() {
        VelocityEngine engine = velocityEngine;
        if (engine == null) {
            synchronized (this) {
                engine = velocityEngine;
                if (engine == null) {
                    engine = newVelocityEngine();
                    velocityEngine = engine;
                }
            }
        }
        return engine;
    }

    private static VelocityEngine newVelocityEngine() {
        VelocityEngine engine = new VelocityEngine();
        engine.setProperty(RuntimeConstants.RUNTIME_REFERENCES_STRICT, true);
        engine.setProperty(RuntimeConstants.STRICT_MATH, true);
        engine.setProperty(RuntimeConstants.RESOURCE_LOADERS, "classpath");
        engine.setProperty("resource.loader.classpath.class", ClasspathResourceLoader.class.getName());
        engine.setProperty(RuntimeConstants.UBERSPECT_CLASSNAME, SecureUberspector.class.getName());
        engine.init();
        return engine;
    }
}
