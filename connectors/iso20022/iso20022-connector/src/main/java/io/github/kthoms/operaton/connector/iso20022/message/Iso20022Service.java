/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;

/**
 * Generates SEPA payment files and reads bank statements. Holds the {@link Settings} only, so it is immutable and
 * thread-safe; one instance serves every thread of an engine.
 */
public final class Iso20022Service {

    private final Settings settings;
    private final CreditTransferFile creditTransfers;
    private final DirectDebitFile directDebits;
    private final StatementReader reader;

    public Iso20022Service(Settings settings) {
        this(settings, Clock.systemUTC());
    }

    /** With the clock that stamps {@code GrpHdr/CreDtTm} when the caller gives no creation time. */
    public Iso20022Service(Settings settings, Clock clock) {
        this.settings = Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(clock, "clock");
        this.creditTransfers = new CreditTransferFile(settings, clock);
        this.directDebits = new DirectDebitFile(settings, clock);
        this.reader = new StatementReader(settings);
    }

    public static Iso20022Service withDefaults() {
        return new Iso20022Service(Settings.defaults());
    }

    public Settings settings() {
        return settings;
    }

    /**
     * Generates a SEPA credit transfer, {@code pain.001.001.09}.
     *
     * @param parameters see {@code Iso20022Action}: {@code messageId}, {@code debtor}, {@code payments}, ...
     * @param transliterate replace common characters outside the SEPA character set instead of rejecting them
     * @throws Iso20022DataException when the input breaks a rule of the message
     */
    public GeneratedMessage generateCreditTransfer(Map<String, Object> parameters, boolean transliterate) {
        return creditTransfers.generate(parameters, transliterate);
    }

    /** Generates a SEPA direct debit, {@code pain.008.001.08}; see {@link #generateCreditTransfer}. */
    public GeneratedMessage generateDirectDebit(Map<String, Object> parameters, boolean transliterate) {
        return directDebits.generate(parameters, transliterate);
    }

    /**
     * Reads a {@code camt.053.001.08} statement.
     *
     * @throws Iso20022DataException for a message that is hostile, not well-formed or not a camt.053.001.08
     */
    public Report readStatement(byte[] message) {
        return toReport(reader.readStatement(message));
    }

    /** Reads a {@code camt.054.001.08} notification; see {@link #readStatement}. */
    public Report readNotification(byte[] message) {
        return toReport(reader.readNotification(message));
    }

    private static Report toReport(StatementReader.Report report) {
        return new Report(
                report.messageId(),
                report.creationDateTime(),
                report.reportCount(),
                report.accountIbans(),
                report.entries());
    }

    /**
     * The result of reading a statement or notification.
     *
     * @param messageId the message identification
     * @param creationDateTime the creation time as written in the message; {@code null} when absent
     * @param reportCount the number of statements or notifications in the message
     * @param accountIbans the distinct account IBANs of the reports
     * @param entries one map per transaction, see {@code Iso20022Action}
     */
    public record Report(
            String messageId,
            String creationDateTime,
            int reportCount,
            java.util.List<String> accountIbans,
            java.util.List<Map<String, Object>> entries) {}
}
