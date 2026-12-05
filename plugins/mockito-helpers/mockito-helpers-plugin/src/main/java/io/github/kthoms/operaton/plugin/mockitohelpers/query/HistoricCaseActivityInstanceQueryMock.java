/*
 * Ported from https://github.com/camunda-community-hub/camunda-platform-7-mockito (Apache-2.0)
 * Original authors: Jan Galinski, Holisticon AG, and the camunda-platform-7-mockito contributors
 * Modifications Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.mockitohelpers.query;

import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.history.HistoricCaseActivityInstance;
import org.operaton.bpm.engine.history.HistoricCaseActivityInstanceQuery;

/** Fluent mock of a HistoricCaseActivityInstanceQuery, bound to a mocked HistoryService. */
public class HistoricCaseActivityInstanceQueryMock
        extends AbstractQueryMock<
                HistoricCaseActivityInstanceQueryMock,
                HistoricCaseActivityInstanceQuery,
                HistoricCaseActivityInstance,
                HistoryService> {

    public HistoricCaseActivityInstanceQueryMock() {
        super(HistoricCaseActivityInstanceQuery.class, HistoryService.class);
    }
}
