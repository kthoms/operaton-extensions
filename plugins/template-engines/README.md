# Template Engines

Adds the JSR 223 template engines Mustache, Velocity and Thymeleaf to the Operaton engine for script tasks, input/output mappings and connector inputs.

## When to use

The Operaton engine itself has no template language beyond its expression languages; FreeMarker comes as the separate module `operaton-template-engines-freemarker` (`org.operaton.template-engines`), which this extension does not replace. Use this extension when a process has to turn process variables into text (an order confirmation e-mail, a letter, a JSON or XML payload, a packing slip) and you want that text written in a template language instead of string concatenation in Groovy or JavaScript:

- **Mustache**: logic-less, the same templates run in other systems (front ends, other back ends).
- **Velocity**: a small programming model (`#foreach`, `#if`, `#parse`), strict about unbound references here.
- **Thymeleaf**: expression templates; the `TEXT` mode for plain text, the `HTML` mode for natural HTML templates for HTML mails.

The templates are inline in the model or external resources (`deployment://`, `classpath://`), and the process variables are the template context.

Not for you when the text is rendered outside the engine (render it where it is sent), or when FreeMarker (its own module, added to the engine's class path) already does what you need.

### Languages

| `scriptFormat` | Engine | Library | Template mode |
|---|---|---|---|
| `mustache` | Mustache.java | `com.github.spullara.mustache.java:compiler` | |
| `velocity` | Apache Velocity | `org.apache.velocity:velocity-engine-core` | |
| `thymeleaf` | Thymeleaf | `org.thymeleaf:thymeleaf` | `TEXT` |
| `thymeleaf-html` | Thymeleaf | the same | `HTML` |

The result of every evaluation is the rendered text, a `String`. The library versions are the ones of `template-engines-plugin/pom.xml`, kept current by Dependabot.

## Installation

Plain engine, or Spring Boot: one dependency. The engines are registered through `META-INF/services/javax.script.ScriptEngineFactory`, which the engine's `ScriptEngineManager` reads from the class path, so there is nothing to register and no plugin class or starter (see [Development](#development)):

```xml
<dependency>
  <groupId>io.github.kthoms.operaton.plugin.template-engines</groupId>
  <artifactId>template-engines-plugin</artifactId>
  <version>VERSION</version>
</dependency>
```

The artifact brings its template libraries with it (Mustache.java, Velocity with Commons Lang, Thymeleaf with AttoParser, Unbescape, OGNL and Javassist). The Operaton engine and SLF4J are `provided`.

Shared engine / distribution: put `template-engines-plugin-VERSION.jar` and the jars of the libraries above into the engine's `lib/` folder, where the engine's class loader sees them. The libraries are Apache-2.0 jars that can clash with other versions of Commons Lang, OGNL or Javassist already on that class path: keep one version of each. A process application that ships the jars in its WAR is not covered by the tests here; the engine's `enableFetchScriptEngineFromProcessApplication` (on by default, checked by the tests) is what makes it look for script engines there.

## Usage

Set `scriptFormat` to the language. A script task, an input or output parameter and the input parameter of a connector are tested here, each with an inline, a `deployment://` and a `classpath://` template.

### Script task

The result is stored in the variable named by `operaton:resultVariable`:

```xml
<bpmn:scriptTask id="renderText" name="Render confirmation text" scriptFormat="mustache"
                 operaton:resultVariable="confirmationText">
  <bpmn:script><![CDATA[Dear {{customer}}, your order {{orderId}} is confirmed.]]></bpmn:script>
</bpmn:scriptTask>
```

### Input and output mapping, connector input

```xml
<operaton:inputOutput>
  <operaton:inputParameter name="body">
    <operaton:script scriptFormat="velocity"><![CDATA[Dear $customer, your order $orderId is confirmed.]]></operaton:script>
  </operaton:inputParameter>
</operaton:inputOutput>
```

The same element works in `<operaton:connector><operaton:inputOutput>` for a connector input such as a mail body.

### External templates

```xml
<operaton:script scriptFormat="thymeleaf-html" resource="classpath://mail/confirmation.html"/>
<bpmn:scriptTask id="t" scriptFormat="mustache" operaton:resource="deployment://mail/confirmation.mustache" operaton:resultVariable="text"/>
```

`classpath://` is read through the class loader of the engine, `deployment://` from the deployment of the process definition (add the template to the deployment next to the `.bpmn`). The engine, not this extension, resolves the location; the template text arrives as the script.

### The template context

Every process variable of the scope is available by its name, as are `execution` (or `task`) and the engine's beans. All three engines read a variable when the template asks for it, so a variable the template does not use is never deserialized: a variable that cannot be deserialized (a class missing from the class path) fails only the templates that use it. Variables the template defines itself (`#set` in Velocity, `th:with` and `th:each` in Thymeleaf) stay local to the rendering and are not written back to the scope.

### Language notes

| | Mustache | Velocity | Thymeleaf |
|---|---|---|---|
| Print a variable | `{{customer}}` (HTML-escaped), `{{{customer}}}` (raw) | `$customer` (raw) | TEXT: `[[${customer}]]` (escaped), `[(${customer})]` (raw); HTML: `th:text` (escaped), `th:utext` (raw) |
| Loop | `{{#items}}{{name}}{{/items}}` | `#foreach($item in $items)$item.name#end` | TEXT: `[# th:each="item : ${items}"][[${item.name}]][/]`; HTML: `th:each` |
| Unbound variable | renders nothing (Mustache specification; `{{^x}}` tests for it) | **error** (strict references) | `null`; a property of it is an **error** |
| Partials | `{{> footer}}` reads `footer.mustache` from the class path only | `#parse("mail/footer.vm")`, `#include(...)` from the class path only | `th:insert` / `th:replace` cannot include a fragment: there is no resolver for it, so `~{footer :: x}` is an error |

Details that matter for mail:

- Mustache `{{name}}` escapes `&`, `<`, `>`, `"`, `'` (as `&#39;`), the backtick and `=`: use `{{{name}}}` in a plain-text mail, or the apostrophe in "O'Brien" is sent as `&#39;`.
- Thymeleaf's locale is `Locale.ROOT` so that a number or date format does not depend on the server; bind a variable `locale` holding a `java.util.Locale` to change it.
- Velocity runs with strict references and strict math; `#parse` and `#include` read the class path only (never the file system); the secure uberspector stops a template from calling methods of a `Thread`, from loading a class (`Class.forName`) and from reaching a class loader.

### What a template can reach

The threat model: the author of a template is the author of the BPMN model, who can already write a Groovy or JavaScript script task, so a template is trusted code; the values of the process variables are untrusted data. The engines are configured so that a template cannot reach more than it needs:

- A variable value is data. A value that looks like a template (`{{x}}`, `$x`, `[[${x}]]`) is printed as it is and never evaluated.
- Mustache partials come from the class path only: a path (`{{> /etc/hosts}}`), a path relative to the working directory and a `file:` or `http:` URL are not read, because the factory uses the library's class path resolver instead of its default resolver (which also reads the file system and URLs).
- Velocity: `#parse` and `#include` read the class path only; the secure uberspector applies (see above).
- Thymeleaf: the templates are strings, there is no resolver for files or URLs (`th:insert` fails, a path in `th:replace` is only text); Thymeleaf 3.1 itself rejects static access (`@java.lang.Runtime@getRuntime()`), members of `Class` (`forName`) and `#ctx`.
- All three see the engine's beans and `execution` (or `task`) like any script, so a template can call the services of the engine: that is not restricted, because it is the trust level of a script task.

### Errors

A broken template fails the command that evaluates it with a `ScriptEvaluationException`, whose cause is a `javax.script.ScriptException` of the extension, whose cause in turn is the library's exception: a syntax error, an unclosed section, an unbound Velocity reference, a failing Thymeleaf expression. The engine rolls the command back (a failed process start leaves no instance, a failed input mapping no task, a failed output mapping leaves the task open and the output parameter unset); nothing is rendered as an empty string in place of an error. Only the Mustache rule above, an unbound name renders nothing, is by the language's specification.

The message of the extension's exception is `<language> template failed: <type of the library exception>[ caused by <type of the root cause>]; ...` (with the template's name after `template` when the caller sets `javax.script.filename`, which the process engine does not). It never contains a variable value or the template text: a library quotes both in its own text (Thymeleaf puts the whole template into its messages, and OGNL reports `Method "x" failed for object <value>`), and the message ends up in the command's exception, in the log and in the message of an incident. The library's text with the line and the reason is in the cause, so in the stack trace of the failure (the job's exception stack trace for a job): that one can contain a variable value and is as sensitive as the variables.

The engine also runs the output mapping when it cancels a task: a process instance whose output mapping is broken has to be cancelled with `skipIoMappings`.

## Configuration

The extension has no properties: the engines are registered by the class path and the languages above are always on. The template libraries have fixed settings (Velocity strict mode, class path resource loading; Thymeleaf non-caching string resolver, `ROOT` locale; Mustache a new factory with the class path resolver per evaluation). The Spring Boot property prefix `operaton.extensions.plugin.template-engines.*` is not used.

| Setting | Value |
|---|---|
| Languages | `mustache`, `velocity`, `thymeleaf`, `thymeleaf-html` (also `Mustache`, `Velocity`, `Thymeleaf`, `Thymeleaf-HTML`) |
| `THREADING` parameter | `MULTITHREADED` (the engine caches one script engine per language and shares it) |
| File extensions | `mustache`, `vm`, `thtxt`, `thhtml` |
| Engine and language version | the `Implementation-Version` of the library's jar; a repackaged jar without one makes `getEngineVersion()` and `getLanguageVersion()` throw an `IllegalStateException` naming the jar (rendering is not affected) |

## Compatibility

Verified in CI against these Operaton versions (from `extension.yml`):

| Operaton | Verified with |
|---|---|
| 2.2 | 2.2.x (latest patch) |
| 2.1 | 2.1.x (latest patch) |
| 2.0 | 2.0.x (latest patch) |

### Internal API

The plugin uses public API only: `javax.script` and the template libraries. It imports no type of an `org.operaton...impl...` package.

## Example

[`example/`](example/): an order confirmation process: Mustache renders the text confirmation in a script task, Thymeleaf the HTML mail body in an input mapping, Velocity the packing slip in an output mapping. From the extension's root: `cd plugins/template-engines`, `docker compose -f example/compose.yaml up -d --wait`, `./mvnw install -Dmaven.test.skip`, `./mvnw -pl example spring-boot:run`, `./mvnw verify` (see its README).

## Development

```bash
cd plugins/template-engines   # the extension's root, with its own Maven Wrapper
./mvnw -B verify
./mvnw -B -pl template-engines-plugin -am verify -Doperaton.version=2.0.0   # another Operaton version (a pin of compatibility/)
```

The tests run a real embedded engine (H2): for every language a script task, an input/output mapping and a connector input parameter (a test connector registered through Operaton Connect), each with an inline template, a `deployment://` and a `classpath://` resource, with the exact rendered output asserted; broken templates fail with the library's message and roll back; the factories, escaping, strictness, partials, what a template can reach, the failure messages and 8 threads on one shared engine instance (every language) are tested through the JSR 223 API, and a scope holding a variable that cannot be deserialized is rendered by every language.

### Design decisions

Maintainer decisions:

- **Registration by `ServiceLoader` only; no plugin class, no starter.** The only way to add a `ScriptEngineFactory` to a running engine configuration is `ProcessEngineConfigurationImpl#getScriptingEngines().addScriptEngineFactory(...)`, and `ScriptingEngines` is an engine-internal type (`org.operaton.bpm.engine.impl.scripting.engine`). The maintainer declined the use of that internal type, so the extension relies on the class-path discovery every engine does anyway and, per `STRUCT-7`, has no starter. The consequence: an engine whose context class loader does not see the jar cannot be helped by a plugin class.
- **Javassist is used under Apache-2.0.** Javassist (a transitive dependency of OGNL) is offered under MPL-1.1, LGPL-2.1 or Apache-2.0; the maintainer accepted the use under Apache-2.0.

Best guesses:

- **Thymeleaf in two languages.** `thymeleaf` renders in the `TEXT` mode (mail bodies, payloads), `thymeleaf-html` in the `HTML` mode: a text-only engine cannot render an HTML template.
- **Strict Velocity.** The upstream engine ran Velocity with its defaults (an unbound `$name` is printed as text). The port fails instead (strict references and math), restricts `#parse`/`#include` to the class path and uses the secure uberspector. This differs from the upstream behaviour on purpose.
- **Mustache stays lenient** about unbound names: it is the language's specification and the basis of inverted sections.
- **No caching of compiled templates.** The script text arrives without a stable identity (the engine passes the text, not the resource name), so a cache would be keyed by the whole text; each evaluation compiles. Thymeleaf's expression cache stays on.
- **Variables are read by name.** Thymeleaf's standard context factory copies every variable of the scope when a rendering starts; this extension's own factory reads a variable only when the template asks, as Mustache and Velocity do.
- **Engine and language version** are the version of the template library on the class path (its manifest `Implementation-Version`), so a Dependabot bump of a library needs no code change. A jar without that entry is an error, not a made-up version.
- **Template libraries are compile dependencies of the artifact**, pinned in `template-engines-plugin/pom.xml` (Dependabot keeps them current); the engine only provides SLF4J.

### Sources and attribution

`VelocityScriptEngine` and `VelocityScriptEngineFactory` are ported from [camunda-community-hub/camunda-7-template-engines-jsr223](https://github.com/camunda-community-hub/camunda-7-template-engines-jsr223) (Apache-2.0, module `velocity`, release 2.2.0): original header kept, "Ported from" line added, restructured on `TemplateScriptEngine`, mapped to Operaton (the upstream names `org.camunda.templateengines` are replaced by this extension's package). See [NOTICE](NOTICE) and [origin.yml](origin.yml). The upstream repository has no Mustache or Thymeleaf module: those engines, the shared base classes and all tests are written for this repository.
