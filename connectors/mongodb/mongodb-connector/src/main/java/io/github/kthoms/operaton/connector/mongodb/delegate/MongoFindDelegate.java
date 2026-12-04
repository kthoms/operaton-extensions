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
 * Java delegate alternative to the {@code mongodb-find} connector. Fields: {@code connection}, {@code database},
 * {@code collection} (required), {@code parameters}, {@code timeout}, {@code filter}, {@code projection}, {@code sort}, {@code skip}, {@code maxDocuments}, {@code truncate}, {@code resultFormat}, {@code resultAs}, {@code decimalsAsStrings}, {@code allowEmpty}, {@code emptyResultErrorCode}; outputs {@code resultVariable} (required), {@code countVariable}, {@code truncatedVariable}. Same semantics as the connector inputs;
 * see {@link AbstractMongoDelegate} for the output variable fields and the rules for JSON-valued fields.
 */
public class MongoFindDelegate extends AbstractMongoDelegate {

    public MongoFindDelegate() {
        super(MongoOperation.FIND);
    }
}
