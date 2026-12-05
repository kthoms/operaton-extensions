/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.example.worker;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** The warehouse's stock and reservations, in memory: what the worker's handlers talk to. */
public final class Warehouse {

    private final Map<String, Integer> stock = new ConcurrentHashMap<>();
    private final Map<String, Reservation> reservations = new ConcurrentHashMap<>();

    /** A reservation of {@code quantity} items of {@code sku}. */
    public record Reservation(String id, String sku, int quantity) {}

    public Warehouse(Map<String, Integer> initialStock) {
        stock.putAll(initialStock);
    }

    /** Reserves the items, or returns {@code null} when the warehouse has fewer than {@code quantity}. */
    public Reservation reserve(String sku, int quantity) {
        boolean[] reserved = new boolean[1];
        stock.computeIfPresent(sku, (key, available) -> {
            if (available < quantity) {
                return available;
            }
            reserved[0] = true;
            return available - quantity;
        });
        if (!reserved[0]) {
            return null;
        }
        Reservation reservation = new Reservation(UUID.randomUUID().toString(), sku, quantity);
        reservations.put(reservation.id(), reservation);
        return reservation;
    }

    /** Puts a reservation back on the shelf; releasing it twice does nothing the second time. */
    public void release(String reservationId) {
        Reservation reservation = reservations.remove(reservationId);
        if (reservation != null) {
            stock.merge(reservation.sku(), reservation.quantity(), Integer::sum);
        }
    }

    public int available(String sku) {
        return stock.getOrDefault(sku, 0);
    }

    public int reservations() {
        return reservations.size();
    }
}
