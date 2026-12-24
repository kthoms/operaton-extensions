/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.AllowanceCharge;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Line;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Party;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Payment;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Totals;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.VatBreakdown;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Reads the EN 16931 model from a CII or UBL document. Reads what is there and reports nothing missing: whether a
 * mandatory field is absent is the business of {@link InvoiceRules}. What cannot be read at all (a number that is not
 * a number, a date that is not a date, a root element that is no invoice) is an {@link EInvoiceDataException} that
 * names the field and never quotes the document. Stateless and thread-safe.
 */
final class InvoiceReader {

    /** The most digits (and the largest exponent) accepted in an amount, a price, a quantity or a rate. */
    private static final int MAX_DIGITS = 40;

    private static final String CII_ROOT = "CrossIndustryInvoice";
    private static final String UBL_INVOICE_NAMESPACE = "urn:oasis:names:specification:ubl:schema:xsd:Invoice-2";
    private static final String UBL_CREDIT_NOTE_NAMESPACE = "urn:oasis:names:specification:ubl:schema:xsd:CreditNote-2";

    /** What was read: the model and the syntax it was read from. */
    record Result(Syntax syntax, EInvoice invoice) {}

    /**
     * @throws EInvoiceDataException when the root element is no CII or UBL invoice or a value cannot be read
     */
    Result read(Document document) {
        Element root = document.getDocumentElement();
        String name = root.getLocalName();
        String namespace = root.getNamespaceURI();
        if (CII_ROOT.equals(name)) {
            return new Result(Syntax.CII, readCii(root));
        }
        if (("Invoice".equals(name) && UBL_INVOICE_NAMESPACE.equals(namespace))
                || ("CreditNote".equals(name) && UBL_CREDIT_NOTE_NAMESPACE.equals(namespace))) {
            return new Result(Syntax.UBL, readUbl(root));
        }
        throw new EInvoiceDataException(
                "The document is not an invoice: expected a CrossIndustryInvoice (CII), or an Invoice or CreditNote (UBL 2.1) as the root element");
    }

    // ---------------------------------------------------------------- CII

    private EInvoice readCii(Element root) {
        Element context = Dom.first(root, "ExchangedDocumentContext");
        Element document = Dom.first(root, "ExchangedDocument");
        Element transaction = Dom.first(root, "SupplyChainTradeTransaction");
        Element agreement = Dom.first(transaction, "ApplicableHeaderTradeAgreement");
        Element delivery = Dom.first(transaction, "ApplicableHeaderTradeDelivery");
        Element settlement = Dom.first(transaction, "ApplicableHeaderTradeSettlement");

        String currency = Dom.text(settlement, "InvoiceCurrencyCode");
        List<Line> lines = new ArrayList<>();
        for (Element item : Dom.children(transaction, "IncludedSupplyChainTradeLineItem")) {
            lines.add(ciiLine(item));
        }
        List<AllowanceCharge> allowancesCharges = new ArrayList<>();
        for (Element element : Dom.children(settlement, "SpecifiedTradeAllowanceCharge")) {
            allowancesCharges.add(new AllowanceCharge(
                    "true".equalsIgnoreCase(Dom.text(element, "ChargeIndicator", "Indicator")),
                    decimal(Dom.text(element, "ActualAmount"), "document allowance or charge amount"),
                    Dom.text(element, "Reason"),
                    Dom.text(element, "CategoryTradeTax", "CategoryCode"),
                    decimal(
                            Dom.text(element, "CategoryTradeTax", "RateApplicablePercent"),
                            "document allowance or charge VAT rate")));
        }
        List<VatBreakdown> vat = new ArrayList<>();
        for (Element element : Dom.children(settlement, "ApplicableTradeTax")) {
            vat.add(new VatBreakdown(
                    Dom.text(element, "CategoryCode"),
                    decimal(Dom.text(element, "RateApplicablePercent"), "VAT breakdown rate"),
                    decimal(Dom.text(element, "BasisAmount"), "VAT breakdown taxable amount"),
                    decimal(Dom.text(element, "CalculatedAmount"), "VAT breakdown tax amount"),
                    Dom.text(element, "ExemptionReason"),
                    Dom.text(element, "ExemptionReasonCode")));
        }
        Element sum = Dom.first(settlement, "SpecifiedTradeSettlementHeaderMonetarySummation");
        Element taxTotal = null;
        for (Element candidate : Dom.children(sum, "TaxTotalAmount")) {
            if (taxTotal == null || (currency != null && currency.equals(Dom.attribute(candidate, "currencyID")))) {
                taxTotal = candidate;
            }
        }
        Totals totals = sum == null
                ? null
                : new Totals(
                        decimal(Dom.text(sum, "LineTotalAmount"), "line total"),
                        decimal(Dom.text(sum, "AllowanceTotalAmount"), "allowance total"),
                        decimal(Dom.text(sum, "ChargeTotalAmount"), "charge total"),
                        decimal(Dom.text(sum, "TaxBasisTotalAmount"), "tax basis total"),
                        decimal(
                                taxTotal == null
                                        ? null
                                        : taxTotal.getTextContent().strip(),
                                "tax total"),
                        decimal(Dom.text(sum, "GrandTotalAmount"), "grand total"),
                        decimal(Dom.text(sum, "TotalPrepaidAmount"), "prepaid amount"),
                        decimal(Dom.text(sum, "RoundingAmount"), "rounding amount"),
                        decimal(Dom.text(sum, "DuePayableAmount"), "due payable amount"));
        Element means = Dom.first(settlement, "SpecifiedTradeSettlementPaymentMeans");
        Payment payment = means == null
                ? null
                : new Payment(
                        Dom.text(means, "TypeCode"),
                        Dom.text(means, "PayeePartyCreditorFinancialAccount", "IBANID"),
                        Dom.text(means, "PayeeSpecifiedCreditorFinancialInstitution", "BICID"),
                        Dom.text(means, "PayeePartyCreditorFinancialAccount", "AccountName"));
        Element terms = Dom.first(settlement, "SpecifiedTradePaymentTerms");
        return new EInvoice(
                Dom.text(context, "GuidelineSpecifiedDocumentContextParameter", "ID"),
                Dom.text(document, "ID"),
                Dom.text(document, "TypeCode"),
                ciiDate(Dom.first(document, "IssueDateTime", "DateTimeString"), "issue date"),
                ciiDate(Dom.first(terms, "DueDateDateTime", "DateTimeString"), "due date"),
                ciiDate(
                        Dom.first(delivery, "ActualDeliverySupplyChainEvent", "OccurrenceDateTime", "DateTimeString"),
                        "delivery date"),
                currency,
                Dom.text(agreement, "BuyerReference"),
                Dom.text(document, "IncludedNote", "Content"),
                Dom.text(terms, "Description"),
                ciiParty(Dom.first(agreement, "SellerTradeParty")),
                ciiParty(Dom.first(agreement, "BuyerTradeParty")),
                payment,
                lines,
                allowancesCharges,
                vat,
                totals);
    }

    private Party ciiParty(Element party) {
        if (party == null) {
            return null;
        }
        String vatId = null;
        String taxNumber = null;
        for (Element registration : Dom.children(party, "SpecifiedTaxRegistration")) {
            Element id = Dom.first(registration, "ID");
            String scheme = Dom.attribute(id, "schemeID");
            String value = Dom.text(registration, "ID");
            if ("VA".equals(scheme) && vatId == null) {
                vatId = value;
            } else if ("FC".equals(scheme) && taxNumber == null) {
                taxNumber = value;
            }
        }
        Element endpoint = Dom.first(party, "URIUniversalCommunication", "URIID");
        Element contact = Dom.first(party, "DefinedTradeContact");
        return new Party(
                Dom.text(party, "Name"),
                Dom.text(party, "PostalTradeAddress", "LineOne"),
                Dom.text(party, "PostalTradeAddress", "LineTwo"),
                Dom.text(party, "PostalTradeAddress", "PostcodeCode"),
                Dom.text(party, "PostalTradeAddress", "CityName"),
                Dom.text(party, "PostalTradeAddress", "CountryID"),
                vatId,
                taxNumber,
                Dom.text(party, "SpecifiedLegalOrganization", "ID"),
                endpoint == null ? null : Dom.text(party, "URIUniversalCommunication", "URIID"),
                Dom.attribute(endpoint, "schemeID"),
                Dom.text(contact, "PersonName"),
                Dom.text(contact, "TelephoneUniversalCommunication", "CompleteNumber"),
                Dom.text(contact, "EmailURIUniversalCommunication", "URIID"));
    }

    private Line ciiLine(Element item) {
        Element quantity = Dom.first(item, "SpecifiedLineTradeDelivery", "BilledQuantity");
        Element settlement = Dom.first(item, "SpecifiedLineTradeSettlement");
        return new Line(
                Dom.text(item, "AssociatedDocumentLineDocument", "LineID"),
                Dom.text(item, "SpecifiedTradeProduct", "Name"),
                Dom.text(item, "SpecifiedTradeProduct", "Description"),
                decimal(quantity == null ? null : Dom.text(quantity), "line quantity"),
                Dom.attribute(quantity, "unitCode"),
                decimal(
                        Dom.text(item, "SpecifiedLineTradeAgreement", "NetPriceProductTradePrice", "ChargeAmount"),
                        "line unit price"),
                decimal(
                        Dom.text(settlement, "SpecifiedTradeSettlementLineMonetarySummation", "LineTotalAmount"),
                        "line total"),
                Dom.text(settlement, "ApplicableTradeTax", "CategoryCode"),
                decimal(Dom.text(settlement, "ApplicableTradeTax", "RateApplicablePercent"), "line VAT rate"));
    }

    private LocalDate ciiDate(Element element, String what) {
        if (element == null) {
            return null;
        }
        String text =
                element.getTextContent() == null ? "" : element.getTextContent().strip();
        if (text.isEmpty()) {
            return null;
        }
        String format = Dom.attribute(element, "format");
        if (format != null && !"102".equals(format)) {
            // the attribute value is part of the document: it is not quoted
            throw new EInvoiceDataException(
                    "The %s has a date format other than 102 (YYYYMMDD), which is the only one supported"
                            .formatted(what));
        }
        try {
            return LocalDate.parse(text, DateTimeFormatter.BASIC_ISO_DATE);
        } catch (DateTimeParseException e) {
            throw new EInvoiceDataException("The %s is not a date in the form YYYYMMDD".formatted(what));
        }
    }

    // ---------------------------------------------------------------- UBL

    private EInvoice readUbl(Element root) {
        boolean creditNote = "CreditNote".equals(root.getLocalName());
        String lineName = creditNote ? "CreditNoteLine" : "InvoiceLine";
        String currency = Dom.text(root, "DocumentCurrencyCode");

        List<Line> lines = new ArrayList<>();
        for (Element line : Dom.children(root, lineName)) {
            Element quantity = Dom.first(line, creditNote ? "CreditedQuantity" : "InvoicedQuantity");
            Element category = Dom.first(line, "Item", "ClassifiedTaxCategory");
            lines.add(new Line(
                    Dom.text(line, "ID"),
                    Dom.text(line, "Item", "Name"),
                    Dom.text(line, "Item", "Description"),
                    decimal(Dom.text(quantity), "line quantity"),
                    Dom.attribute(quantity, "unitCode"),
                    decimal(Dom.text(line, "Price", "PriceAmount"), "line unit price"),
                    decimal(Dom.text(line, "LineExtensionAmount"), "line total"),
                    Dom.text(category, "ID"),
                    decimal(Dom.text(category, "Percent"), "line VAT rate")));
        }
        List<AllowanceCharge> allowancesCharges = new ArrayList<>();
        for (Element element : Dom.children(root, "AllowanceCharge")) {
            allowancesCharges.add(new AllowanceCharge(
                    "true".equalsIgnoreCase(Dom.text(element, "ChargeIndicator")),
                    decimal(Dom.text(element, "Amount"), "document allowance or charge amount"),
                    Dom.text(element, "AllowanceChargeReason"),
                    Dom.text(element, "TaxCategory", "ID"),
                    decimal(Dom.text(element, "TaxCategory", "Percent"), "document allowance or charge VAT rate")));
        }
        List<VatBreakdown> vat = new ArrayList<>();
        Element docTaxTotal = null;
        for (Element taxTotal : Dom.children(root, "TaxTotal")) {
            if (docTaxTotal == null
                    || (currency != null
                            && currency.equals(Dom.attribute(Dom.first(taxTotal, "TaxAmount"), "currencyID")))) {
                docTaxTotal = taxTotal;
            }
        }
        for (Element subtotal : Dom.children(docTaxTotal, "TaxSubtotal")) {
            Element category = Dom.first(subtotal, "TaxCategory");
            vat.add(new VatBreakdown(
                    Dom.text(category, "ID"),
                    decimal(Dom.text(category, "Percent"), "VAT breakdown rate"),
                    decimal(Dom.text(subtotal, "TaxableAmount"), "VAT breakdown taxable amount"),
                    decimal(Dom.text(subtotal, "TaxAmount"), "VAT breakdown tax amount"),
                    Dom.text(category, "TaxExemptionReason"),
                    Dom.text(category, "TaxExemptionReasonCode")));
        }
        Element monetary = Dom.first(root, "LegalMonetaryTotal");
        Totals totals = monetary == null
                ? null
                : new Totals(
                        decimal(Dom.text(monetary, "LineExtensionAmount"), "line total"),
                        decimal(Dom.text(monetary, "AllowanceTotalAmount"), "allowance total"),
                        decimal(Dom.text(monetary, "ChargeTotalAmount"), "charge total"),
                        decimal(Dom.text(monetary, "TaxExclusiveAmount"), "tax basis total"),
                        decimal(Dom.text(docTaxTotal, "TaxAmount"), "tax total"),
                        decimal(Dom.text(monetary, "TaxInclusiveAmount"), "grand total"),
                        decimal(Dom.text(monetary, "PrepaidAmount"), "prepaid amount"),
                        decimal(Dom.text(monetary, "PayableRoundingAmount"), "rounding amount"),
                        decimal(Dom.text(monetary, "PayableAmount"), "due payable amount"));
        Element means = Dom.first(root, "PaymentMeans");
        Payment payment = means == null
                ? null
                : new Payment(
                        Dom.text(means, "PaymentMeansCode"),
                        Dom.text(means, "PayeeFinancialAccount", "ID"),
                        Dom.text(means, "PayeeFinancialAccount", "FinancialInstitutionBranch", "ID"),
                        Dom.text(means, "PayeeFinancialAccount", "Name"));
        return new EInvoice(
                Dom.text(root, "CustomizationID"),
                Dom.text(root, "ID"),
                Dom.text(root, creditNote ? "CreditNoteTypeCode" : "InvoiceTypeCode"),
                ublDate(Dom.text(root, "IssueDate"), "issue date"),
                ublDate(
                        creditNote ? Dom.text(root, "PaymentMeans", "PaymentDueDate") : Dom.text(root, "DueDate"),
                        "due date"),
                ublDate(Dom.text(root, "Delivery", "ActualDeliveryDate"), "delivery date"),
                currency,
                Dom.text(root, "BuyerReference"),
                Dom.text(root, "Note"),
                Dom.text(root, "PaymentTerms", "Note"),
                ublParty(Dom.first(root, "AccountingSupplierParty", "Party")),
                ublParty(Dom.first(root, "AccountingCustomerParty", "Party")),
                payment,
                lines,
                allowancesCharges,
                vat,
                totals);
    }

    private Party ublParty(Element party) {
        if (party == null) {
            return null;
        }
        String vatId = null;
        String taxNumber = null;
        for (Element scheme : Dom.children(party, "PartyTaxScheme")) {
            String kind = Dom.text(scheme, "TaxScheme", "ID");
            if ("VAT".equals(kind) && vatId == null) {
                vatId = Dom.text(scheme, "CompanyID");
            } else if (kind != null && !"VAT".equals(kind) && taxNumber == null) {
                taxNumber = Dom.text(scheme, "CompanyID");
            }
        }
        Element endpoint = Dom.first(party, "EndpointID");
        String name = Dom.text(party, "PartyLegalEntity", "RegistrationName");
        if (name == null) {
            name = Dom.text(party, "PartyName", "Name");
        }
        return new Party(
                name,
                Dom.text(party, "PostalAddress", "StreetName"),
                Dom.text(party, "PostalAddress", "AdditionalStreetName"),
                Dom.text(party, "PostalAddress", "PostalZone"),
                Dom.text(party, "PostalAddress", "CityName"),
                Dom.text(party, "PostalAddress", "Country", "IdentificationCode"),
                vatId,
                taxNumber,
                Dom.text(party, "PartyLegalEntity", "CompanyID"),
                Dom.text(endpoint),
                Dom.attribute(endpoint, "schemeID"),
                Dom.text(party, "Contact", "Name"),
                Dom.text(party, "Contact", "Telephone"),
                Dom.text(party, "Contact", "ElectronicMail"));
    }

    private LocalDate ublDate(String text, String what) {
        if (text == null) {
            return null;
        }
        try {
            // xs:date may carry a time zone suffix; the date itself is the first ten characters
            return LocalDate.parse(text.length() > 10 ? text.substring(0, 10) : text);
        } catch (DateTimeParseException e) {
            throw new EInvoiceDataException("The %s is not a date in the form YYYY-MM-DD".formatted(what));
        }
    }

    // ---------------------------------------------------------------- values

    private static BigDecimal decimal(String text, String what) {
        if (text == null) {
            return null;
        }
        BigDecimal value;
        try {
            value = new BigDecimal(text.strip());
        } catch (NumberFormatException e) {
            throw new EInvoiceDataException("The %s is not a number".formatted(what));
        }
        if (value.precision() > MAX_DIGITS || Math.abs(value.scale()) > MAX_DIGITS) {
            // an exponent such as 1E+999999 would make every later addition allocate enormous numbers
            throw new EInvoiceDataException(
                    "The %s has more than %d digits or an extreme exponent".formatted(what, MAX_DIGITS));
        }
        return value;
    }
}
