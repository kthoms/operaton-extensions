/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

import java.util.List;
import org.apache.olingo.commons.api.edm.EdmPrimitiveTypeKind;
import org.apache.olingo.commons.api.edm.FullQualifiedName;
import org.apache.olingo.commons.api.edm.provider.CsdlAbstractEdmProvider;
import org.apache.olingo.commons.api.edm.provider.CsdlEntityContainer;
import org.apache.olingo.commons.api.edm.provider.CsdlEntityContainerInfo;
import org.apache.olingo.commons.api.edm.provider.CsdlEntitySet;
import org.apache.olingo.commons.api.edm.provider.CsdlEntityType;
import org.apache.olingo.commons.api.edm.provider.CsdlNavigationProperty;
import org.apache.olingo.commons.api.edm.provider.CsdlNavigationPropertyBinding;
import org.apache.olingo.commons.api.edm.provider.CsdlProperty;
import org.apache.olingo.commons.api.edm.provider.CsdlPropertyRef;
import org.apache.olingo.commons.api.edm.provider.CsdlSchema;

/** The data model of the services the Olingo conformance test parses requests against. */
final class OlingoEdmProvider extends CsdlAbstractEdmProvider {

    static final String NAMESPACE = "Sales";
    static final FullQualifiedName CUSTOMER = new FullQualifiedName(NAMESPACE, "Customer");
    static final FullQualifiedName ACCOUNT = new FullQualifiedName(NAMESPACE, "Account");
    static final FullQualifiedName LINE = new FullQualifiedName(NAMESPACE, "Line");
    static final FullQualifiedName CONTAINER = new FullQualifiedName(NAMESPACE, "Container");

    private static CsdlProperty property(String name, EdmPrimitiveTypeKind kind) {
        return new CsdlProperty().setName(name).setType(kind.getFullQualifiedName());
    }

    @Override
    public CsdlEntityType getEntityType(FullQualifiedName name) {
        if (CUSTOMER.equals(name)) {
            return new CsdlEntityType()
                    .setName("Customer")
                    .setKey(List.of(new CsdlPropertyRef().setName("Id")))
                    .setProperties(List.of(
                            property("Id", EdmPrimitiveTypeKind.String),
                            property("Name", EdmPrimitiveTypeKind.String),
                            property("Credit", EdmPrimitiveTypeKind.Decimal),
                            property("Quantity", EdmPrimitiveTypeKind.Int32),
                            property("Active", EdmPrimitiveTypeKind.Boolean),
                            property("Since", EdmPrimitiveTypeKind.DateTimeOffset),
                            property("Birth", EdmPrimitiveTypeKind.Date),
                            property("Ref", EdmPrimitiveTypeKind.Guid),
                            property("Wait", EdmPrimitiveTypeKind.Duration)))
                    .setNavigationProperties(List.of(new CsdlNavigationProperty()
                            .setName("Lines")
                            .setType(LINE)
                            .setCollection(true)));
        }
        if (ACCOUNT.equals(name)) {
            return new CsdlEntityType()
                    .setName("Account")
                    .setKey(List.of(new CsdlPropertyRef().setName("Id")))
                    .setProperties(List.of(property("Id", EdmPrimitiveTypeKind.Guid)));
        }
        if (LINE.equals(name)) {
            return new CsdlEntityType()
                    .setName("Line")
                    .setKey(List.of(new CsdlPropertyRef().setName("OrderID"), new CsdlPropertyRef().setName("LineNo")))
                    .setProperties(List.of(
                            property("OrderID", EdmPrimitiveTypeKind.Int32),
                            property("LineNo", EdmPrimitiveTypeKind.Int32),
                            property("Note", EdmPrimitiveTypeKind.String)));
        }
        return null;
    }

    @Override
    public CsdlEntitySet getEntitySet(FullQualifiedName container, String name) {
        if (!CONTAINER.equals(container)) {
            return null;
        }
        return switch (name) {
            case "Customers" ->
                new CsdlEntitySet()
                        .setName(name)
                        .setType(CUSTOMER)
                        .setNavigationPropertyBindings(List.of(new CsdlNavigationPropertyBinding()
                                .setPath("Lines")
                                .setTarget("Lines")));
            case "Accounts" -> new CsdlEntitySet().setName(name).setType(ACCOUNT);
            case "Lines" -> new CsdlEntitySet().setName(name).setType(LINE);
            default -> null;
        };
    }

    @Override
    public CsdlEntityContainer getEntityContainer() {
        return new CsdlEntityContainer()
                .setName("Container")
                .setEntitySets(List.of(
                        getEntitySet(CONTAINER, "Customers"),
                        getEntitySet(CONTAINER, "Accounts"),
                        getEntitySet(CONTAINER, "Lines")));
    }

    @Override
    public CsdlEntityContainerInfo getEntityContainerInfo(FullQualifiedName container) {
        return container == null || CONTAINER.equals(container)
                ? new CsdlEntityContainerInfo().setContainerName(CONTAINER)
                : null;
    }

    @Override
    public List<CsdlSchema> getSchemas() {
        return List.of(new CsdlSchema()
                .setNamespace(NAMESPACE)
                .setEntityTypes(List.of(getEntityType(CUSTOMER), getEntityType(ACCOUNT), getEntityType(LINE)))
                .setEntityContainer(getEntityContainer()));
    }
}
