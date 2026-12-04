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

import static org.mockito.Mockito.when;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.function.Supplier;
import org.mockito.Answers;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;
import org.operaton.bpm.engine.query.Query;

/**
 * Mocks the fluent behavior of a query: every call that returns a query returns the mock itself, so
 * {@code query.processInstanceId("x").active().orderByTaskCreateTime().asc().list()} needs no chained
 * stubbing. {@code list()}, {@code singleResult()}, {@code count()} and {@code listPage()} return what you
 * stub with the methods of this class; unstubbed they return Mockito's defaults.
 *
 * @param <M> the type of the concrete query mock (for the fluent {@link #forService(Object)})
 * @param <Q> the type of the query
 * @param <R> the type of the query result
 * @param <S> the type of the service that creates the query
 */
public abstract class AbstractQueryMock<M extends AbstractQueryMock<M, Q, R, S>, Q extends Query<?, R>, R, S>
        implements Supplier<Q> {

    private final Q query;
    private final Method createMethod;

    /**
     * @param queryType the type of the query to mock
     * @param serviceType the type of the service that creates the query; it must have a no-argument method
     *     {@code create<QueryType>()}
     */
    protected AbstractQueryMock(Class<Q> queryType, Class<S> serviceType) {
        this.query = Mockito.mock(queryType, new FluentAnswer(queryType));
        this.createMethod = createMethod(queryType, serviceType);
    }

    /**
     * @param result what {@code list()} returns
     * @return the query mock
     */
    public Q list(List<R> result) {
        when(query.list()).thenReturn(result);
        return get();
    }

    /**
     * @param result what {@code singleResult()} returns
     * @return the query mock
     */
    public Q singleResult(R result) {
        when(query.singleResult()).thenReturn(result);
        return get();
    }

    /**
     * @param result what {@code count()} returns
     * @return the query mock
     */
    public Q count(long result) {
        when(query.count()).thenReturn(result);
        return get();
    }

    /**
     * @param result what {@code listPage(firstResult, maxResults)} returns
     * @param firstResult the first result argument to match
     * @param maxResults the maximum results argument to match
     * @return the query mock
     */
    public Q listPage(List<R> result, int firstResult, int maxResults) {
        when(query.listPage(firstResult, maxResults)).thenReturn(result);
        return get();
    }

    /**
     * Makes the mocked service return this query from its create method.
     *
     * @param service a Mockito mock of the service
     * @return this
     * @throws IllegalArgumentException if the service is not a Mockito mock
     */
    @SuppressWarnings("unchecked")
    public M forService(S service) {
        if (service == null || !Mockito.mockingDetails(service).isMock()) {
            throw new IllegalArgumentException("the service must be a Mockito mock but was " + service);
        }
        try {
            when(createMethod.invoke(service)).thenReturn(get());
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException("cannot stub " + createMethod, e);
        }
        return (M) this;
    }

    /**
     * @return the mocked query
     */
    @Override
    public final Q get() {
        return query;
    }

    private static Method createMethod(Class<?> queryType, Class<?> serviceType) {
        String name = "create" + queryType.getSimpleName();
        try {
            return serviceType.getMethod(name);
        } catch (NoSuchMethodException e) {
            throw new IllegalArgumentException(serviceType.getName() + " has no method " + name + "()", e);
        }
    }

    /** Returns the mock for every method that returns a query, so that the fluent API chains. */
    private record FluentAnswer(Class<?> queryType) implements Answer<Object> {
        @Override
        public Object answer(InvocationOnMock invocation) throws Throwable {
            Class<?> returnType = invocation.getMethod().getReturnType();
            if (queryType.isAssignableFrom(returnType) || Query.class.isAssignableFrom(returnType)) {
                return invocation.getMock();
            }
            return Answers.RETURNS_DEFAULTS.answer(invocation);
        }
    }
}
