/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.mongodb;

import com.mongodb.MongoException;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoCursor;
import com.mongodb.client.model.CountOptions;
import com.mongodb.client.model.InsertManyOptions;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.InsertManyResult;
import com.mongodb.client.result.InsertOneResult;
import com.mongodb.client.result.UpdateResult;
import io.github.kthoms.operaton.connector.mongodb.internal.BsonConverter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs the {@link MongoOperation}s against the connections of a {@link MongoClientRegistry}. Used by the connectors,
 * the delegates and directly from Java. Stateless apart from the registry; thread-safe.
 *
 * <p>Writes require an acknowledged write concern: with {@code w=0} the driver reports no counts, so such a call fails
 * instead of pretending to know what happened.
 */
public final class MongoOperations {

    private static final Logger LOG = LoggerFactory.getLogger(MongoOperations.class);

    private final MongoClientRegistry registry;

    public MongoOperations(MongoClientRegistry registry) {
        this.registry = registry;
    }

    /** Operations on the registry of the current process engine (or the shared one). */
    public static MongoOperations current() {
        return new MongoOperations(MongoConnectors.current());
    }

    /**
     * Runs one operation.
     *
     * @param inputs the inputs, see {@link MongoParameters}; names the operation does not read fail
     * @param parameters values of the {@code $param} placeholders
     * @return the outputs of the operation, see {@link MongoOperation#outputs()}
     * @throws MongoConnectorException on invalid input and on every failure of the database
     * @throws org.operaton.bpm.engine.delegate.BpmnError if an empty result was configured to raise a business error
     */
    public Map<String, Object> execute(
            MongoOperation operation, Map<String, Object> inputs, BsonConverter.Parameters parameters) {
        for (Map.Entry<String, Object> input : inputs.entrySet()) {
            if (MongoParameters.isKnownInput(input.getKey()) && !operation.reads(input.getKey())) {
                throw new MongoConnectorException(
                        "Input '" + input.getKey() + "' is not used by " + operation.connectorId());
            }
        }
        String collectionName = MongoParameters.text(inputs.get(MongoParameters.COLLECTION));
        if (collectionName == null || collectionName.isBlank()) {
            throw new MongoConnectorException("Input 'collection' is required for " + operation.connectorId());
        }
        MongoClientRegistry.Connection connection =
                registry.connection(MongoParameters.text(inputs.get(MongoParameters.CONNECTION)));
        String databaseName = MongoParameters.text(inputs.get(MongoParameters.DATABASE));
        if (databaseName == null || databaseName.isBlank()) {
            databaseName = connection.database();
        }
        if (databaseName == null) {
            throw new MongoConnectorException("Connection '" + connection.name() + "' has no default database;"
                    + " set 'database' on the connection or on the call");
        }
        Integer timeoutSeconds = MongoParameters.integer(MongoParameters.TIMEOUT, inputs.get(MongoParameters.TIMEOUT));
        Duration timeout = timeoutSeconds == null ? connection.defaultTimeout() : Duration.ofSeconds(timeoutSeconds);

        MongoCollection<BsonDocument> collection =
                connection.client().getDatabase(databaseName).getCollection(collectionName, BsonDocument.class);
        if (!timeout.isZero()) {
            collection = collection.withTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS);
        }
        try {
            return switch (operation) {
                case FIND -> find(collection, connection, inputs, parameters);
                case INSERT -> insert(collection, inputs, parameters);
                case UPDATE -> update(collection, connection, inputs, parameters);
                case DELETE -> delete(collection, connection, inputs, parameters);
                case AGGREGATE -> aggregate(collection, connection, inputs, parameters);
                case COUNT -> count(collection, connection, inputs, parameters);
            };
        } catch (IllegalArgumentException e) {
            throw new MongoConnectorException(
                    operation.connectorId() + " on connection '" + connection.name() + "' rejected its input: "
                            + e.getMessage(),
                    e);
        } catch (MongoException e) {
            LOG.debug("{} on connection '{}' failed", operation.connectorId(), connection.name(), e);
            throw new MongoConnectorException(
                    operation.connectorId() + " on connection '" + connection.name() + "', " + databaseName + "."
                            + collectionName + " failed (code " + e.getCode() + "): " + e.getMessage(),
                    e);
        }
    }

    // ------------------------------------------------------------------ find / aggregate

    private static Map<String, Object> find(
            MongoCollection<BsonDocument> collection,
            MongoClientRegistry.Connection connection,
            Map<String, Object> in,
            BsonConverter.Parameters parameters) {
        ResultOptions options = resultOptions(connection, in);
        BsonDocument filter = optionalFilter(connection, in, parameters);
        FindIterable<BsonDocument> find = collection.find(filter);
        if (in.get(MongoParameters.PROJECTION) != null) {
            find.projection(query(connection, MongoParameters.PROJECTION, in, parameters));
        }
        if (in.get(MongoParameters.SORT) != null) {
            find.sort(BsonConverter.document(MongoParameters.SORT, in.get(MongoParameters.SORT), parameters));
        }
        Integer skip = MongoParameters.integer(MongoParameters.SKIP, in.get(MongoParameters.SKIP));
        if (skip != null) {
            find.skip(skip);
        }
        if (options.limit() > 0) {
            find.limit(options.limit() + 1);
        }
        List<BsonDocument> documents = new ArrayList<>();
        find.into(documents);
        return shape(documents, options);
    }

    private static Map<String, Object> aggregate(
            MongoCollection<BsonDocument> collection,
            MongoClientRegistry.Connection connection,
            Map<String, Object> in,
            BsonConverter.Parameters parameters) {
        ResultOptions options = resultOptions(connection, in);
        List<BsonDocument> pipeline =
                BsonConverter.documents(MongoParameters.PIPELINE, in.get(MongoParameters.PIPELINE), parameters, true);
        guard(connection, MongoParameters.PIPELINE, pipeline);
        if (!connection.allowWriteStages()) {
            for (BsonDocument stage : pipeline) {
                BsonConverter.rejectWriteStages(MongoParameters.PIPELINE, stage);
            }
        }
        List<BsonDocument> documents = new ArrayList<>();
        try (MongoCursor<BsonDocument> cursor = collection.aggregate(pipeline).iterator()) {
            while (cursor.hasNext() && (options.limit() == 0 || documents.size() <= options.limit())) {
                documents.add(cursor.next());
            }
        }
        return shape(documents, options);
    }

    private record ResultOptions(
            ResultFormat format,
            int limit,
            boolean truncate,
            boolean allowEmpty,
            String errorCode,
            boolean json,
            boolean decimalsAsStrings) {}

    private static ResultOptions resultOptions(MongoClientRegistry.Connection connection, Map<String, Object> in) {
        ResultFormat format = in.get(MongoParameters.RESULT_FORMAT) == null
                ? ResultFormat.LIST
                : ResultFormat.parse(in.get(MongoParameters.RESULT_FORMAT));
        Integer max = MongoParameters.integer(MongoParameters.MAX_DOCUMENTS, in.get(MongoParameters.MAX_DOCUMENTS));
        int limit = format == ResultFormat.SINGLE_DOCUMENT ? 1 : max != null ? max : connection.defaultMaxDocuments();
        return new ResultOptions(
                format,
                limit,
                MongoParameters.bool(MongoParameters.TRUNCATE, in.get(MongoParameters.TRUNCATE), false),
                MongoParameters.bool(MongoParameters.ALLOW_EMPTY, in.get(MongoParameters.ALLOW_EMPTY), false),
                MongoParameters.text(in.get(MongoParameters.EMPTY_RESULT_ERROR_CODE)),
                parseResultAs(in.get(MongoParameters.RESULT_AS)),
                MongoParameters.bool(
                        MongoParameters.DECIMALS_AS_STRINGS, in.get(MongoParameters.DECIMALS_AS_STRINGS), true));
    }

    static boolean parseResultAs(Object value) {
        if (value == null) {
            return false;
        }
        String text = value.toString().trim();
        if (text.equalsIgnoreCase("json")) {
            return true;
        }
        if (text.equalsIgnoreCase("java")) {
            return false;
        }
        throw new MongoConnectorException("Unknown resultAs '" + value + "'; supported: java, json");
    }

    private static Map<String, Object> shape(List<BsonDocument> fetched, ResultOptions o) {
        boolean more = o.limit() > 0 && fetched.size() > o.limit();
        List<Map<String, Object>> documents = new ArrayList<>();
        for (BsonDocument document : fetched.subList(0, more ? o.limit() : fetched.size())) {
            documents.add(BsonConverter.toJava(document));
        }
        MongoResults.Shaped shaped = MongoResults.shape(
                new MongoResults.Fetched(documents, more),
                o.format(),
                o.truncate(),
                o.allowEmpty(),
                o.errorCode(),
                o.json(),
                o.decimalsAsStrings(),
                o.limit());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(MongoParameters.RESULT, shaped.value());
        out.put(MongoParameters.COUNT, shaped.count());
        out.put(MongoParameters.TRUNCATED, shaped.truncated());
        return out;
    }

    // ------------------------------------------------------------------ writes

    private static Map<String, Object> insert(
            MongoCollection<BsonDocument> collection, Map<String, Object> in, BsonConverter.Parameters parameters) {
        Object one = in.get(MongoParameters.DOCUMENT);
        Object many = in.get(MongoParameters.DOCUMENTS);
        if ((one == null) == (many == null)) {
            throw new MongoConnectorException("mongodb-insert needs exactly one of 'document' and 'documents'");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (one != null) {
            if (in.containsKey(MongoParameters.ORDERED)) {
                throw new MongoConnectorException("Input 'ordered' only applies to 'documents'");
            }
            InsertOneResult result =
                    collection.insertOne(BsonConverter.document(MongoParameters.DOCUMENT, one, parameters));
            requireAcknowledged(result.wasAcknowledged());
            Object id = BsonConverter.toJava(result.getInsertedId());
            out.put(MongoParameters.INSERTED_ID, id);
            out.put(MongoParameters.INSERTED_IDS, List.of(id));
            out.put(MongoParameters.INSERTED_COUNT, 1);
            return out;
        }
        List<BsonDocument> documents = BsonConverter.documents(MongoParameters.DOCUMENTS, many, parameters);
        if (documents.isEmpty()) {
            throw new MongoConnectorException("'documents' is empty; there is nothing to insert");
        }
        InsertManyResult result = collection.insertMany(
                documents,
                new InsertManyOptions()
                        .ordered(MongoParameters.bool(MongoParameters.ORDERED, in.get(MongoParameters.ORDERED), true)));
        requireAcknowledged(result.wasAcknowledged());
        List<Object> ids = new ArrayList<>();
        for (int i = 0; i < documents.size(); i++) {
            BsonValue id = result.getInsertedIds().get(i);
            ids.add(BsonConverter.toJava(id));
        }
        out.put(MongoParameters.INSERTED_ID, ids.get(0));
        out.put(MongoParameters.INSERTED_IDS, ids);
        out.put(MongoParameters.INSERTED_COUNT, ids.size());
        return out;
    }

    private static Map<String, Object> update(
            MongoCollection<BsonDocument> collection,
            MongoClientRegistry.Connection connection,
            Map<String, Object> in,
            BsonConverter.Parameters parameters) {
        BsonDocument filter = requiredFilter(connection, "mongodb-update", in, parameters);
        Object update = in.get(MongoParameters.UPDATE);
        if (update == null) {
            throw new MongoConnectorException("Input 'update' is required for mongodb-update");
        }
        UpdateOptions options = new UpdateOptions()
                .upsert(MongoParameters.bool(MongoParameters.UPSERT, in.get(MongoParameters.UPSERT), false));
        if (in.get(MongoParameters.ARRAY_FILTERS) != null) {
            List<BsonDocument> arrayFilters = BsonConverter.documents(
                    MongoParameters.ARRAY_FILTERS, in.get(MongoParameters.ARRAY_FILTERS), parameters);
            guard(connection, MongoParameters.ARRAY_FILTERS, arrayFilters);
            options.arrayFilters(arrayFilters);
        }
        boolean many = MongoParameters.bool(MongoParameters.MANY, in.get(MongoParameters.MANY), false);
        UpdateResult result;
        if (BsonConverter.isArray(update)) {
            List<BsonDocument> pipeline = BsonConverter.documents(MongoParameters.UPDATE, update, parameters, true);
            guard(connection, MongoParameters.UPDATE, pipeline);
            result = many
                    ? collection.updateMany(filter, pipeline, options)
                    : collection.updateOne(filter, pipeline, options);
        } else {
            BsonDocument document = BsonConverter.document(MongoParameters.UPDATE, update, parameters);
            guard(connection, MongoParameters.UPDATE, document);
            result = many
                    ? collection.updateMany(filter, document, options)
                    : collection.updateOne(filter, document, options);
        }
        requireAcknowledged(result.wasAcknowledged());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(MongoParameters.MATCHED_COUNT, result.getMatchedCount());
        out.put(MongoParameters.MODIFIED_COUNT, result.getModifiedCount());
        out.put(
                MongoParameters.UPSERTED_ID,
                result.getUpsertedId() == null ? null : BsonConverter.toJava(result.getUpsertedId()));
        return out;
    }

    private static Map<String, Object> delete(
            MongoCollection<BsonDocument> collection,
            MongoClientRegistry.Connection connection,
            Map<String, Object> in,
            BsonConverter.Parameters parameters) {
        BsonDocument filter = requiredFilter(connection, "mongodb-delete", in, parameters);
        boolean many = MongoParameters.bool(MongoParameters.MANY, in.get(MongoParameters.MANY), false);
        DeleteResult result = many ? collection.deleteMany(filter) : collection.deleteOne(filter);
        requireAcknowledged(result.wasAcknowledged());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(MongoParameters.DELETED_COUNT, result.getDeletedCount());
        return out;
    }

    private static Map<String, Object> count(
            MongoCollection<BsonDocument> collection,
            MongoClientRegistry.Connection connection,
            Map<String, Object> in,
            BsonConverter.Parameters parameters) {
        boolean estimated = MongoParameters.bool(MongoParameters.ESTIMATED, in.get(MongoParameters.ESTIMATED), false);
        long count;
        if (estimated) {
            if (in.get(MongoParameters.FILTER) != null) {
                throw new MongoConnectorException(
                        "'estimated' counts from collection metadata and cannot use a 'filter'");
            }
            count = collection.estimatedDocumentCount();
        } else {
            BsonDocument filter = optionalFilter(connection, in, parameters);
            count = collection.countDocuments(filter, new CountOptions());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(MongoParameters.COUNT, count);
        return out;
    }

    private static BsonDocument requiredFilter(
            MongoClientRegistry.Connection connection,
            String id,
            Map<String, Object> in,
            BsonConverter.Parameters parameters) {
        if (in.get(MongoParameters.FILTER) == null) {
            throw new MongoConnectorException(
                    "Input 'filter' is required for " + id + "; pass {} explicitly to match every document");
        }
        return query(connection, MongoParameters.FILTER, in, parameters);
    }

    /**
     * The filter of find and count. An absent filter matches every document; a filter that is present but null (an
     * expression that yielded nothing) fails instead of silently matching every document.
     */
    private static BsonDocument optionalFilter(
            MongoClientRegistry.Connection connection, Map<String, Object> in, BsonConverter.Parameters parameters) {
        if (!in.containsKey(MongoParameters.FILTER)) {
            return new BsonDocument();
        }
        if (in.get(MongoParameters.FILTER) == null) {
            throw new MongoConnectorException(
                    "Input 'filter' is set but null; omit it to match every document, or" + " pass {} explicitly");
        }
        return query(connection, MongoParameters.FILTER, in, parameters);
    }

    /** A document input (filter, projection) with placeholders bound, checked against the connection's policy. */
    private static BsonDocument query(
            MongoClientRegistry.Connection connection,
            String name,
            Map<String, Object> in,
            BsonConverter.Parameters parameters) {
        BsonDocument document = BsonConverter.document(name, in.get(name), parameters);
        guard(connection, name, document);
        return document;
    }

    private static void guard(MongoClientRegistry.Connection connection, String name, List<BsonDocument> documents) {
        for (BsonDocument document : documents) {
            guard(connection, name, document);
        }
    }

    private static void guard(MongoClientRegistry.Connection connection, String name, BsonDocument document) {
        if (!connection.allowServerSideJavaScript()) {
            BsonConverter.rejectServerSideJavaScript(name, document);
        }
    }

    private static void requireAcknowledged(boolean acknowledged) {
        if (!acknowledged) {
            throw new MongoConnectorException(
                    "The write was not acknowledged (write concern w=0); the connector needs an acknowledged write"
                            + " concern to report the outcome");
        }
    }
}
