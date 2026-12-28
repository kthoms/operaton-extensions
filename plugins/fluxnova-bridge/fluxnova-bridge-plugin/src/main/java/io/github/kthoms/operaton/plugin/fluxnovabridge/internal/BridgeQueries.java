/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.NotImplemented;
import java.util.ArrayList;
import java.util.List;
import org.finos.fluxnova.bpm.engine.impl.AbstractQuery;
import org.finos.fluxnova.bpm.engine.impl.Direction;
import org.finos.fluxnova.bpm.engine.impl.Page;
import org.finos.fluxnova.bpm.engine.impl.QueryOrderingProperty;
import org.finos.fluxnova.bpm.engine.query.QueryProperty;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * What the bridge identity queries share: running an Operaton query as a query of the Fluxnova identity provider.
 * The paging (first and most results) and every ordering are copied onto the Fluxnova query; the criteria are copied
 * by each query through the Fluxnova fluent API, so a criterion the Fluxnova query does not support fails the way
 * it fails there.
 */
final class BridgeQueries {

    private BridgeQueries() {}

    /** The Fluxnova query as the Fluxnova query base it must extend to be run by the bridge. */
    static AbstractQuery<?, ?> asAbstractQuery(Object foreignQuery, String created) {
        if (!(foreignQuery instanceof AbstractQuery<?, ?> query)) {
            throw new IllegalStateException("Fluxnova bridge: the Fluxnova identity provider's " + created
                    + " returned "
                    + (foreignQuery == null ? "null" : foreignQuery.getClass().getName())
                    + ", not a query that extends org.finos.fluxnova.bpm.engine.impl.AbstractQuery");
        }
        return query;
    }

    /** Copies the paging and the orderings of the Operaton query onto the Fluxnova query. */
    static void copyPagingAndOrdering(
            org.operaton.bpm.engine.impl.AbstractQuery<?, ?> operaton, AbstractQuery<?, ?> foreign) {
        foreign.setFirstResult(operaton.getFirstResult());
        foreign.setMaxResults(operaton.getMaxResults());
        List<QueryOrderingProperty> orderings = new ArrayList<>();
        for (org.operaton.bpm.engine.impl.QueryOrderingProperty ordering : operaton.getOrderingProperties()) {
            orderings.add(ordering(ordering));
        }
        foreign.setOrderingProperties(orderings);
    }

    private static QueryOrderingProperty ordering(org.operaton.bpm.engine.impl.QueryOrderingProperty operaton) {
        if (operaton.getRelationConditions() != null
                && !operaton.getRelationConditions().isEmpty()) {
            // an identity query orders by its own properties; a relation condition (an ordering by a variable or a
            // related entity) has no Fluxnova counterpart the bridge converts
            throw NotImplemented.of(QueryOrderingProperty.class, "setRelationConditions");
        }
        QueryOrderingProperty foreign = new QueryOrderingProperty(
                operaton.getRelation(), Bridge.toForeign(operaton.getQueryProperty(), QueryProperty.class));
        org.operaton.bpm.engine.impl.Direction direction = operaton.getDirection();
        if (direction != null) {
            Direction foreignDirection = Direction.findByName(direction.getName());
            if (foreignDirection == null) {
                throw new IllegalStateException(
                        "Fluxnova bridge: no Fluxnova query direction named " + direction.getName());
            }
            foreign.setDirection(foreignDirection);
        }
        return foreign;
    }

    /** The Fluxnova page of an Operaton page ({@code null} for {@code null}: the paging is on the query then). */
    static Page page(org.operaton.bpm.engine.impl.Page operaton) {
        return operaton == null ? null : new Page(operaton.getFirstResult(), operaton.getMaxResults());
    }

    /** The Fluxnova view of the command context the query runs in. */
    static org.finos.fluxnova.bpm.engine.impl.interceptor.CommandContext foreignContext(CommandContext commandContext) {
        return Bridge.toForeign(commandContext, org.finos.fluxnova.bpm.engine.impl.interceptor.CommandContext.class);
    }
}
