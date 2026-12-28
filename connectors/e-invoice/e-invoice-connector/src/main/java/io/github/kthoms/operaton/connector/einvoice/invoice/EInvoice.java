/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * The EN 16931 semantic model of an invoice, as far as this connector reads and writes it; the same model for CII and
 * UBL. Every field can be {@code null} (or an empty list) because a parsed document may lack it: the rules in
 * {@link InvoiceRules} report what is missing. Money is {@link BigDecimal}, dates are {@link LocalDate}, so nothing
 * depends on the default locale or time zone. Immutable.
 *
 * @param guidelineId the specification identifier (BT-24), which names the profile
 * @param number the invoice number (BT-1)
 * @param typeCode the invoice type code, UNTDID 1001 (BT-3): {@code 380} invoice, {@code 381} credit note
 * @param issueDate the issue date (BT-2)
 * @param dueDate the payment due date (BT-9)
 * @param deliveryDate the actual delivery date (BT-72)
 * @param currency the invoice currency code, ISO 4217 (BT-5)
 * @param buyerReference the buyer reference (BT-10), for XRechnung the Leitweg-ID
 * @param note the invoice note (BT-22)
 * @param paymentTerms the payment terms text (BT-20)
 * @param seller the seller (BG-4)
 * @param buyer the buyer (BG-7)
 * @param payment the payment instructions for a credit transfer (BG-16, BG-17)
 * @param lines the invoice lines (BG-25)
 * @param allowancesCharges the document level allowances and charges (BG-20, BG-21)
 * @param vatBreakdown the VAT breakdown (BG-23)
 * @param totals the document totals (BG-22)
 */
public record EInvoice(
        String guidelineId,
        String number,
        String typeCode,
        LocalDate issueDate,
        LocalDate dueDate,
        LocalDate deliveryDate,
        String currency,
        String buyerReference,
        String note,
        String paymentTerms,
        Party seller,
        Party buyer,
        Payment payment,
        List<Line> lines,
        List<AllowanceCharge> allowancesCharges,
        List<VatBreakdown> vatBreakdown,
        Totals totals) {

    public EInvoice {
        lines = lines == null ? List.of() : List.copyOf(lines);
        allowancesCharges = allowancesCharges == null ? List.of() : List.copyOf(allowancesCharges);
        vatBreakdown = vatBreakdown == null ? List.of() : List.copyOf(vatBreakdown);
    }

    /**
     * A trading party.
     *
     * @param name the name (BT-27, BT-44)
     * @param street the street (BT-35, BT-50)
     * @param additionalStreet the additional address line (BT-36, BT-51)
     * @param postalCode the postal code (BT-38, BT-53)
     * @param city the city (BT-37, BT-52)
     * @param country the country code, ISO 3166-1 alpha-2 (BT-40, BT-55)
     * @param vatId the VAT identifier (BT-31, BT-48)
     * @param taxNumber the tax registration identifier (BT-32)
     * @param legalId the legal registration identifier (BT-30, BT-47)
     * @param endpointId the electronic address (BT-34, BT-49)
     * @param endpointScheme the scheme of the electronic address, code list EAS
     * @param contactName the contact person (BT-41)
     * @param contactPhone the contact telephone (BT-42)
     * @param contactEmail the contact e-mail address (BT-43)
     */
    public record Party(
            String name,
            String street,
            String additionalStreet,
            String postalCode,
            String city,
            String country,
            String vatId,
            String taxNumber,
            String legalId,
            String endpointId,
            String endpointScheme,
            String contactName,
            String contactPhone,
            String contactEmail) {}

    /**
     * The payment instructions of a credit transfer.
     *
     * @param meansCode the payment means type code, UNTDID 4461 (BT-81), for example {@code 58} SEPA credit transfer
     * @param iban the payment account identifier (BT-84)
     * @param bic the payment service provider identifier (BT-86)
     * @param accountName the payment account name (BT-85)
     */
    public record Payment(String meansCode, String iban, String bic, String accountName) {}

    /**
     * An invoice line.
     *
     * @param id the line identifier (BT-126)
     * @param name the item name (BT-153)
     * @param description the item description (BT-154)
     * @param quantity the invoiced quantity (BT-129)
     * @param unitCode the unit of measure, UN/ECE Recommendation 20 (BT-130)
     * @param unitPrice the item net price (BT-146)
     * @param lineTotal the invoice line net amount (BT-131)
     * @param vatCategory the VAT category code, UNTDID 5305 (BT-151)
     * @param vatRate the VAT rate in percent (BT-152)
     */
    public record Line(
            String id,
            String name,
            String description,
            BigDecimal quantity,
            String unitCode,
            BigDecimal unitPrice,
            BigDecimal lineTotal,
            String vatCategory,
            BigDecimal vatRate) {}

    /**
     * A document level allowance or charge.
     *
     * @param charge {@code true} for a charge (BG-21), {@code false} for an allowance (BG-20)
     * @param amount the amount (BT-92, BT-99)
     * @param reason the reason text (BT-97, BT-104)
     * @param vatCategory the VAT category code (BT-95, BT-102)
     * @param vatRate the VAT rate in percent (BT-96, BT-103)
     */
    public record AllowanceCharge(
            boolean charge, BigDecimal amount, String reason, String vatCategory, BigDecimal vatRate) {}

    /**
     * One line of the VAT breakdown.
     *
     * @param category the VAT category code (BT-118)
     * @param rate the VAT category rate in percent (BT-119)
     * @param basisAmount the VAT category taxable amount (BT-116)
     * @param taxAmount the VAT category tax amount (BT-117)
     * @param exemptionReason the exemption reason text (BT-120)
     * @param exemptionReasonCode the exemption reason code (BT-121)
     */
    public record VatBreakdown(
            String category,
            BigDecimal rate,
            BigDecimal basisAmount,
            BigDecimal taxAmount,
            String exemptionReason,
            String exemptionReasonCode) {}

    /**
     * The document totals.
     *
     * @param lineTotal the sum of invoice line net amounts (BT-106)
     * @param allowanceTotal the sum of document level allowances (BT-107)
     * @param chargeTotal the sum of document level charges (BT-108)
     * @param taxBasisTotal the invoice total amount without VAT (BT-109)
     * @param taxTotal the invoice total VAT amount (BT-110)
     * @param grandTotal the invoice total amount with VAT (BT-112)
     * @param prepaid the paid amount (BT-113)
     * @param rounding the rounding amount (BT-114)
     * @param duePayable the amount due for payment (BT-115)
     */
    public record Totals(
            BigDecimal lineTotal,
            BigDecimal allowanceTotal,
            BigDecimal chargeTotal,
            BigDecimal taxBasisTotal,
            BigDecimal taxTotal,
            BigDecimal grandTotal,
            BigDecimal prepaid,
            BigDecimal rounding,
            BigDecimal duePayable) {}
}
