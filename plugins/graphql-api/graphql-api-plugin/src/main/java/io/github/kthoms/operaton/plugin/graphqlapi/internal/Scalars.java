/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.internal;

import graphql.GraphQLContext;
import graphql.execution.CoercedVariables;
import graphql.language.IntValue;
import graphql.language.StringValue;
import graphql.language.Value;
import graphql.schema.Coercing;
import graphql.schema.CoercingParseLiteralException;
import graphql.schema.CoercingParseValueException;
import graphql.schema.CoercingSerializeException;
import graphql.schema.GraphQLScalarType;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/** The scalars {@code DateTime} (an {@link Instant} in ISO-8601 form) and {@code Long} (a 64-bit integer). */
public final class Scalars {

    public static final GraphQLScalarType DATE_TIME = GraphQLScalarType.newScalar()
            .name("DateTime")
            .description("An instant in ISO-8601 format")
            .coercing(new Coercing<Instant, String>() {
                @Override
                public String serialize(Object input, GraphQLContext context, Locale locale) {
                    if (input instanceof Instant instant) {
                        return instant.toString();
                    }
                    throw new CoercingSerializeException("expected an Instant but was " + input);
                }

                @Override
                public Instant parseValue(Object input, GraphQLContext context, Locale locale) {
                    if (input instanceof String text) {
                        return parse(text, true);
                    }
                    throw new CoercingParseValueException("expected an ISO-8601 string but was " + input);
                }

                @Override
                public Instant parseLiteral(
                        Value<?> input, CoercedVariables variables, GraphQLContext context, Locale locale) {
                    if (input instanceof StringValue text) {
                        return parse(text.getValue(), false);
                    }
                    throw new CoercingParseLiteralException("expected an ISO-8601 string but was " + input);
                }

                private Instant parse(String text, boolean value) {
                    try {
                        return Instant.parse(text);
                    } catch (DateTimeParseException e) {
                        String message = "'" + text + "' is not an ISO-8601 instant";
                        throw value
                                ? new CoercingParseValueException(message, e)
                                : new CoercingParseLiteralException(message, e);
                    }
                }
            })
            .build();

    public static final GraphQLScalarType LONG = GraphQLScalarType.newScalar()
            .name("Long")
            .description("A 64-bit integer")
            .coercing(new Coercing<Long, Long>() {
                @Override
                public Long serialize(Object input, GraphQLContext context, Locale locale) {
                    if (input instanceof Long || input instanceof Integer || input instanceof Short) {
                        return ((Number) input).longValue();
                    }
                    throw new CoercingSerializeException("expected a Long but was " + input);
                }

                @Override
                public Long parseValue(Object input, GraphQLContext context, Locale locale) {
                    if (input instanceof Long || input instanceof Integer || input instanceof Short) {
                        return ((Number) input).longValue();
                    }
                    throw new CoercingParseValueException("expected an integer but was " + input);
                }

                @Override
                public Long parseLiteral(
                        Value<?> input, CoercedVariables variables, GraphQLContext context, Locale locale) {
                    if (input instanceof IntValue number) {
                        try {
                            return number.getValue().longValueExact();
                        } catch (ArithmeticException e) {
                            throw new CoercingParseLiteralException(
                                    "'" + number.getValue() + "' does not fit a Long", e);
                        }
                    }
                    throw new CoercingParseLiteralException("expected an integer but was " + input);
                }
            })
            .build();

    private Scalars() {}
}
