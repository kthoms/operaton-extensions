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
package io.github.kthoms.operaton.connector.mongodb.delegate;

import io.github.kthoms.operaton.connector.mongodb.MongoOperation;

/**
 * Java delegate alternative to the {@code mongodb-update} connector. Fields: {@code connection}, {@code database},
 * {@code collection} (required), {@code parameters}, {@code timeout}, {@code filter}, {@code update}, {@code upsert}, {@code many}, {@code arrayFilters}; outputs {@code matchedCountVariable}, {@code modifiedCountVariable}, {@code upsertedIdVariable}. Same semantics as the connector inputs;
 * see {@link AbstractMongoDelegate} for the output variable fields and the rules for JSON-valued fields.
 */
public class MongoUpdateDelegate extends AbstractMongoDelegate {

    public MongoUpdateDelegate() {
        super(MongoOperation.UPDATE);
    }
}
