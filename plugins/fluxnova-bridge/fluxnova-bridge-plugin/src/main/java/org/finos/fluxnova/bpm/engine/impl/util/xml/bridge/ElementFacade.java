// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.finos.fluxnova.bpm.engine.impl.util.xml.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.ConvertingList;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import java.util.List;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.impl.util.xml.Element;

/**
 * The Fluxnova 7 view of an Operaton parsed XML element, as a parse listener receives it: attributes by name, the child
 * elements (a live view of the Operaton element's list), the tag name and the text. Every other member is inherited
 * and throws {@code NotImplemented}.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class ElementFacade extends Element implements Adapter<org.operaton.bpm.engine.impl.util.xml.Element> {

    private final org.operaton.bpm.engine.impl.util.xml.Element delegate;

    public ElementFacade(org.operaton.bpm.engine.impl.util.xml.Element delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.util.xml.Element unwrap() {
        return delegate;
    }

    @Override
    public String attribute(String name) {
        try {
            return delegate.attribute(name);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public List<Element> elements() {
        try {
            return new ConvertingList<Element, org.operaton.bpm.engine.impl.util.xml.Element>(
                    delegate.elements(),
                    operaton -> Bridge.toForeign(operaton, Element.class),
                    foreign -> Bridge.toOperaton(foreign, org.operaton.bpm.engine.impl.util.xml.Element.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getTagName() {
        try {
            return delegate.getTagName();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public String getText() {
        try {
            return delegate.getText();
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Adapter<?> adapter && delegate.equals(adapter.unwrap());
    }

    @Override
    public int hashCode() {
        return delegate.hashCode();
    }

    @Override
    public String toString() {
        return delegate.toString();
    }
}
