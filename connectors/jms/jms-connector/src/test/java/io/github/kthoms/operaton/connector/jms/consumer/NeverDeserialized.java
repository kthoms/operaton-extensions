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
package io.github.kthoms.operaton.connector.jms.consumer;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;

/** An {@code ObjectMessage} payload that records whether anybody deserialized it. */
public final class NeverDeserialized implements Serializable {

    private static final long serialVersionUID = 1L;

    public static volatile boolean deserialized;

    public static void reset() {
        deserialized = false;
    }

    private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
        deserialized = true;
        in.defaultReadObject();
    }
}
